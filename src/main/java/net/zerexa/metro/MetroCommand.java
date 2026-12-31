package net.zerexa.metro;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;
import org.jetbrains.annotations.NotNull;

import java.util.*;

public final class MetroCommand implements CommandExecutor, TabCompleter {
    private final ZerexaMetro plugin;
    public MetroCommand(ZerexaMetro plugin) { this.plugin = plugin; }
    private MetroStore store() { return plugin.store; }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player p) plugin.gui.openMain(p); else list(sender);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "list" -> list(sender);
            case "gui" -> {
                if (sender instanceof Player p) plugin.gui.openMain(p);
                else ZerexaMetro.err(sender, "仅玩家可用");
            }
            case "help" -> help(sender);
            case "station" -> station(sender, args);
            case "line" -> line(sender, args);
            case "train" -> train(sender, args);
            case "sign" -> sign(sender, args);
            case "gate" -> gate(sender, args);
            case "ticket" -> ticket(sender, args);
            case "reload" -> reload(sender);
            case "next" -> next(sender, args);
            case "map" -> map(sender, args);
            case "board" -> board(sender, args);
            default -> ZerexaMetro.err(sender, "未知子命令, /metro help");
        }
        return true;
    }

    private void help(CommandSender s) {
        String[] lines = {
            "图形界面: /metro gui (无参数直接打开)",
            "建站: /metro station create <id> <中文名> [英文名] (站在停车点执行)",
            "      /metro station list|delete <id>|setnation <id> <国家代码|none>",
            "建线: /metro line create <id> <中文名> <颜色> [英文名]",
            "      /metro line addstation <线id> <站id> - 按顺序加站",
            "      /metro line addpoint <线id> - 在当前位置加途经点 (弯道走向)",
            "      /metro line nodes <线id> - 查看节点顺序",
            "      /metro line set <线id> <speed|dwell|cars|fare|loop|nation|autotrains> <值>",
            "      /metro line list|delete <id>",
            "列车: /metro train spawn <线id> [起始站id] | remove <线id> | list",
            "站牌: /metro sign <站id> [线id] - 看着墙面执行, 生成 MetroFont 站牌",
            "闸机: /metro gate create <站id> - 看着栅栏门/门执行; gate list|delete",
            "车票: /metro ticket buy - 购买车票 (上车/过闸自动使用)",
            "其他: /metro list 线路总览 · /metro reload 重载 metro-data.yml",
            "乘客: /metro next <站id> 下一班车 · /metro map <线id> 线路图",
            "发车牌: /metro board <站id> <线id> 看着墙生成动态发车牌",
            "快车: /metro line set <线id> stopping <站id,站id|all> 只停指定站",
            "车型: /metro line set <线id> train <sp1900|mlr|r211|none> · scale <倍率>",
        };
        s.sendMessage(Component.text("== ZerexaMetro ==", NamedTextColor.AQUA));
        for (String l : lines) s.sendMessage(Component.text(l, NamedTextColor.GRAY));
    }

    private boolean admin(CommandSender s) {
        if (s.hasPermission("zerexa.metro.admin")) return true;
        ZerexaMetro.err(s, "需要交通管理员权限 (zerexa.metro.admin)");
        return false;
    }

    private Player player(CommandSender s) {
        if (s instanceof Player p) return p;
        ZerexaMetro.err(s, "只能由玩家执行");
        return null;
    }

    private void list(CommandSender s) {
        if (store().lines.isEmpty()) {
            ZerexaMetro.msg(s, "尚无线路。建站: /metro station create, 建线: /metro line create, 详见 /metro help");
            return;
        }
        for (MetroModel.Line line : store().lines.values()) {
            List<MetroModel.Station> sts = line.stations(store());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < sts.size(); i++) {
                if (i > 0) sb.append(" - ");
                sb.append(sts.get(i).name);
            }
            s.sendMessage(plugin.lineComponent(line)
                    .append(Component.text("  " + sb + (line.loop ? " (环线)" : ""), NamedTextColor.GRAY)));
        }
        if (!plugin.trains.isEmpty()) {
            ZerexaMetro.msg(s, "运行中列车 " + plugin.trains.size() + " 列");
            for (Train t : plugin.trains) ZerexaMetro.msg(s, "  " + t.status());
        }
    }

    private void station(CommandSender s, String[] args) {
        if (args.length < 2) { ZerexaMetro.err(s, "/metro station create|list|delete|setnation"); return; }
        switch (args[1].toLowerCase()) {
            case "create" -> {
                if (!admin(s)) return;
                Player p = player(s); if (p == null) return;
                if (args.length < 4) { ZerexaMetro.err(s, "用法: /metro station create <id> <中文名> [英文名]"); return; }
                String id = args[2].toLowerCase();
                if (store().stations.containsKey(id)) { ZerexaMetro.err(s, "车站 id 已存在: " + id); return; }
                Location l = p.getLocation();
                MetroModel.Station st = new MetroModel.Station();
                st.id = id; st.name = args[3];
                st.nameEn = args.length > 4 ? String.join(" ", Arrays.copyOfRange(args, 4, args.length)) : "";
                st.world = l.getWorld().getName();
                st.x = l.getX(); st.y = l.getY(); st.z = l.getZ(); st.yaw = l.getYaw();
                store().stations.put(id, st);
                store().saveAsync();
                ZerexaMetro.msg(s, "车站 " + st.name + " (" + id + ") 已创建于当前位置");
            }
            case "list" -> {
                if (store().stations.isEmpty()) { ZerexaMetro.msg(s, "暂无车站"); return; }
                for (MetroModel.Station st : store().stations.values())
                    ZerexaMetro.msg(s, st.id + " · " + st.name
                            + (st.nameEn.isBlank() ? "" : " " + st.nameEn)
                            + " · " + st.world + " " + (int) st.x + "," + (int) st.y + "," + (int) st.z
                            + (st.nation.isBlank() ? "" : " · 国家 " + st.nation));
            }
            case "delete" -> {
                if (!admin(s) || args.length < 3) return;
                if (store().stations.remove(args[2].toLowerCase()) != null) {
                    store().saveAsync();
                    ZerexaMetro.msg(s, "车站已删除 (线路节点引用需手动清理)");
                } else ZerexaMetro.err(s, "车站不存在");
            }
            case "setnation" -> {
                if (!admin(s) || args.length < 4) return;
                MetroModel.Station st = store().stations.get(args[2].toLowerCase());
                if (st == null) { ZerexaMetro.err(s, "车站不存在"); return; }
                st.nation = args[3].equalsIgnoreCase("none") ? "" : args[3].toUpperCase();
                store().saveAsync();
                ZerexaMetro.msg(s, st.name + " 所属国家: " + (st.nation.isBlank() ? "无" : st.nation)
                        + " (跨境列车将在此站边检)");
            }
            default -> ZerexaMetro.err(s, "/metro station create|list|delete|setnation");
        }
    }

    private void line(CommandSender s, String[] args) {
        if (args.length < 2) { ZerexaMetro.err(s, "/metro line create|list|addstation|addpoint|nodes|set|delete"); return; }
        switch (args[1].toLowerCase()) {
            case "create" -> {
                if (!admin(s)) return;
                if (args.length < 5) { ZerexaMetro.err(s, "用法: /metro line create <id> <中文名> <颜色> [英文名]"); return; }
                String id = args[2].toLowerCase();
                if (store().lines.containsKey(id)) { ZerexaMetro.err(s, "线路 id 已存在"); return; }
                MetroModel.Line line = new MetroModel.Line();
                line.id = id; line.name = args[3]; line.color = args[4];
                line.nameEn = args.length > 5 ? String.join(" ", Arrays.copyOfRange(args, 5, args.length)) : "";
                line.speed = plugin.getConfig().getDouble("default-speed", 14);
                line.dwellSeconds = plugin.getConfig().getInt("default-dwell-seconds", 8);
                line.cars = plugin.getConfig().getInt("default-cars", 3);
                store().lines.put(id, line);
                store().saveAsync();
                ZerexaMetro.msg(s, "线路 " + line.name + " (" + id + ") 已创建, 用 /metro line addstation "
                        + id + " <站id> 按顺序加站");
            }
            case "list" -> list(s);
            case "addstation" -> {
                if (!admin(s) || args.length < 4) return;
                MetroModel.Line line = store().lines.get(args[2].toLowerCase());
                MetroModel.Station st = store().stations.get(args[3].toLowerCase());
                if (line == null || st == null) { ZerexaMetro.err(s, "线路或车站不存在"); return; }
                line.nodes.add(MetroModel.Node.station(st.id));
                store().saveAsync();
                ZerexaMetro.msg(s, line.name + " 已加入车站 " + st.name + " (第 "
                        + line.stations(store()).size() + " 站)");
            }
            case "addpoint" -> {
                if (!admin(s) || args.length < 3) return;
                Player p = player(s); if (p == null) return;
                MetroModel.Line line = store().lines.get(args[2].toLowerCase());
                if (line == null) { ZerexaMetro.err(s, "线路不存在"); return; }
                line.nodes.add(MetroModel.Node.waypoint(p.getLocation()));
                store().saveAsync();
                ZerexaMetro.msg(s, line.name + " 已在当前位置加途经点 (节点共 " + line.nodes.size() + ")");
            }
            case "nodes" -> {
                if (args.length < 3) return;
                MetroModel.Line line = store().lines.get(args[2].toLowerCase());
                if (line == null) { ZerexaMetro.err(s, "线路不存在"); return; }
                int i = 1;
                for (MetroModel.Node n : line.nodes) {
                    if (n.isStation()) {
                        MetroModel.Station st = store().stations.get(n.stationId.toLowerCase());
                        ZerexaMetro.msg(s, i++ + ". [站] " + (st != null ? st.name : n.stationId + " (缺失!)"));
                    } else {
                        ZerexaMetro.msg(s, i++ + ". [途经点] " + (int) n.x + "," + (int) n.y + "," + (int) n.z);
                    }
                }
            }
            case "set" -> {
                if (!admin(s) || args.length < 5) {
                    if (args.length >= 2) ZerexaMetro.err(s, "用法: /metro line set <线id> <speed|dwell|cars|fare|loop|nation|autotrains> <值>");
                    return;
                }
                MetroModel.Line line = store().lines.get(args[2].toLowerCase());
                if (line == null) { ZerexaMetro.err(s, "线路不存在"); return; }
                try {
                    switch (args[3].toLowerCase()) {
                        case "speed" -> line.speed = Double.parseDouble(args[4]);
                        case "dwell" -> line.dwellSeconds = Integer.parseInt(args[4]);
                        case "cars" -> line.cars = Math.max(1, Integer.parseInt(args[4]));
                        case "fare" -> line.fare = Double.parseDouble(args[4]);
                        case "loop" -> line.loop = Boolean.parseBoolean(args[4]);
                        case "nation" -> line.nation = args[4].equalsIgnoreCase("none") ? "" : args[4].toUpperCase();
                        case "autotrains" -> line.autoTrains = Math.max(0, Integer.parseInt(args[4]));
                        case "train" -> line.trainType = args[4].toLowerCase();
                        case "scale" -> line.trainScale = Double.parseDouble(args[4]);
                        case "stopping" -> {
                            line.stoppingStations.clear();
                            if (!args[4].equalsIgnoreCase("all"))
                                for (String id : args[4].split(",")) line.stoppingStations.add(id.trim());
                        }
                        default -> { ZerexaMetro.err(s, "可设置: speed/dwell/cars/fare/loop/nation/autotrains/stopping/train/scale"); return; }
                    }
                } catch (NumberFormatException e) { ZerexaMetro.err(s, "数值无效"); return; }
                store().saveAsync();
                ZerexaMetro.msg(s, line.name + " " + args[3] + " = " + args[4] + " (新发列车生效)");
            }
            case "delete" -> {
                if (!admin(s) || args.length < 3) return;
                plugin.removeTrains(args[2]);
                if (store().lines.remove(args[2].toLowerCase()) != null) {
                    store().saveAsync();
                    ZerexaMetro.msg(s, "线路已删除");
                } else ZerexaMetro.err(s, "线路不存在");
            }
            default -> ZerexaMetro.err(s, "/metro line create|list|addstation|addpoint|nodes|set|delete");
        }
    }

    private void train(CommandSender s, String[] args) {
        if (args.length < 2) { ZerexaMetro.err(s, "/metro train spawn|remove|list"); return; }
        switch (args[1].toLowerCase()) {
            case "spawn" -> {
                if (!admin(s) || args.length < 3) return;
                MetroModel.Line line = store().lines.get(args[2].toLowerCase());
                if (line == null) { ZerexaMetro.err(s, "线路不存在"); return; }
                int startIdx = 0;
                if (args.length > 3) {
                    List<MetroModel.Station> sts = line.stations(store());
                    for (int i = 0; i < sts.size(); i++)
                        if (sts.get(i).id.equalsIgnoreCase(args[3])) startIdx = i;
                }
                Train t = plugin.spawnTrain(line, startIdx);
                if (t != null) ZerexaMetro.msg(s, line.name + " 列车已发车: " + t.status());
                else ZerexaMetro.err(s, "发车失败: 线路至少需要 2 座车站");
            }
            case "remove" -> {
                if (!admin(s)) return;
                plugin.removeTrains(args.length > 2 ? args[2] : null);
                ZerexaMetro.msg(s, "列车已撤除");
            }
            case "list" -> {
                if (plugin.trains.isEmpty()) { ZerexaMetro.msg(s, "暂无运行列车"); return; }
                for (Train t : plugin.trains) ZerexaMetro.msg(s, t.status());
            }
            default -> ZerexaMetro.err(s, "/metro train spawn|remove|list");
        }
    }

    private void sign(CommandSender s, String[] args) {
        if (!admin(s) || args.length < 2) {
            if (args.length < 2) ZerexaMetro.err(s, "用法: /metro sign <站id> [线id] (看着墙面)");
            return;
        }
        Player p = player(s); if (p == null) return;
        MetroModel.Station st = store().stations.get(args[1].toLowerCase());
        if (st == null) { ZerexaMetro.err(s, "车站不存在"); return; }
        MetroModel.Line line = args.length > 2 ? store().lines.get(args[2].toLowerCase()) : null;
        RayTraceResult ray = p.rayTraceBlocks(6);
        if (ray == null || ray.getHitBlock() == null || ray.getHitBlockFace() == null
                || ray.getHitBlockFace() == BlockFace.UP || ray.getHitBlockFace() == BlockFace.DOWN) {
            ZerexaMetro.err(s, "请看着一面墙执行"); return;
        }
        Block target = ray.getHitBlock().getRelative(ray.getHitBlockFace());
        target.setType(Material.OAK_WALL_SIGN);
        if (target.getBlockData() instanceof WallSign ws) {
            ws.setFacing(ray.getHitBlockFace());
            target.setBlockData(ws);
        }
        if (target.getState() instanceof Sign signState) {
            var side = signState.getSide(org.bukkit.block.sign.Side.FRONT);
            if (line != null) side.line(0, plugin.lineComponent(line));
            side.line(1, plugin.stationComponent(st, ""));
            side.line(2, Component.text(st.nation.isBlank() ? "" : "国家 " + st.nation,
                    NamedTextColor.GRAY));
            side.line(3, Component.text("ZerexaMetro", NamedTextColor.DARK_GRAY));
            signState.setWaxed(true);
            signState.update();
        }
        ZerexaMetro.msg(s, st.name + " 站牌已生成 (MetroFont)");
    }

    private void gate(CommandSender s, String[] args) {
        if (args.length < 2) { ZerexaMetro.err(s, "/metro gate create <站id> | list | delete"); return; }
        switch (args[1].toLowerCase()) {
            case "create" -> {
                if (!admin(s) || args.length < 3) return;
                Player p = player(s); if (p == null) return;
                MetroModel.Station st = store().stations.get(args[2].toLowerCase());
                if (st == null) { ZerexaMetro.err(s, "车站不存在"); return; }
                RayTraceResult ray = p.rayTraceBlocks(6);
                if (ray == null || ray.getHitBlock() == null) {
                    ZerexaMetro.err(s, "请看着闸机方块 (栅栏门/门) 执行"); return;
                }
                Block b = ray.getHitBlock();
                MetroModel.Gate g = new MetroModel.Gate();
                g.stationId = st.id; g.world = b.getWorld().getName();
                g.x = b.getX(); g.y = b.getY(); g.z = b.getZ();
                store().gates.removeIf(old -> old.key().equals(g.key()));
                store().gates.add(g);
                store().saveAsync();
                ZerexaMetro.msg(s, st.name + " 闸机已注册: 右键扣费开门");
            }
            case "list" -> {
                if (store().gates.isEmpty()) { ZerexaMetro.msg(s, "暂无闸机"); return; }
                for (MetroModel.Gate g : store().gates)
                    ZerexaMetro.msg(s, g.stationId + " · " + g.key());
            }
            case "delete" -> {
                if (!admin(s)) return;
                Player p = player(s); if (p == null) return;
                RayTraceResult ray = p.rayTraceBlocks(6);
                if (ray == null || ray.getHitBlock() == null) { ZerexaMetro.err(s, "看着闸机执行"); return; }
                Block b = ray.getHitBlock();
                String key = b.getWorld().getName() + ":" + b.getX() + "," + b.getY() + "," + b.getZ();
                if (store().gates.removeIf(g -> g.key().equals(key))) {
                    store().saveAsync();
                    ZerexaMetro.msg(s, "闸机已删除");
                } else ZerexaMetro.err(s, "该方块不是闸机");
            }
            default -> ZerexaMetro.err(s, "/metro gate create|list|delete");
        }
    }

    private void ticket(CommandSender s, String[] args) {
        Player p = player(s); if (p == null) return;
        double fare = plugin.getConfig().getDouble("default-fare", 2.0);
        if (plugin.economy() != null && fare > 0) {
            if (!plugin.economy().has(p, fare)) { ZerexaMetro.err(s, "余额不足: 车票 " + fare); return; }
            plugin.economy().withdrawPlayer(p, fare);
        }
        ItemStack ticket = new ItemStack(Material.PAPER);
        ItemMeta meta = ticket.getItemMeta();
        meta.displayName(Component.text("地铁车票", NamedTextColor.AQUA)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text("上车或过闸时自动使用", NamedTextColor.GRAY)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)));
        meta.getPersistentDataContainer().set(ZerexaMetro.TICKET_KEY,
                PersistentDataType.STRING, "single");
        ticket.setItemMeta(meta);
        p.getInventory().addItem(ticket);
        ZerexaMetro.msg(s, "已购买车票 (" + fare + ")");
    }

    private void next(CommandSender s, String[] args) {
        if (args.length < 2) { ZerexaMetro.err(s, "用法: /metro next <站id>"); return; }
        MetroModel.Station station = store().stations.get(args[1].toLowerCase());
        if (station == null) { ZerexaMetro.err(s, "车站不存在"); return; }
        boolean any = false;
        for (MetroModel.Line line : store().lines.values()) {
            if (line.stations(store()).stream().noneMatch(st -> st.id.equals(station.id))) continue;
            int best = -1;
            for (Train train : plugin.trains) {
                if (!train.line.id.equals(line.id)) continue;
                int eta = train.etaSeconds(station.id);
                if (eta >= 0 && (best < 0 || eta < best)) best = eta;
            }
            any = true;
            ZerexaMetro.msg(s, line.name + " @ " + station.name + ": "
                    + (!line.stopsAt(station) ? "快车不停靠本站"
                        : best < 0 ? "暂无列车" : best <= 15 ? "列车进站中"
                        : "下一班约 " + (best / 60) + "分" + String.format("%02d", best % 60) + "秒"));
        }
        if (!any) ZerexaMetro.msg(s, station.name + " 暂无线路经过");
    }

    private void map(CommandSender s, String[] args) {
        Player p = player(s); if (p == null) return;
        if (args.length < 2) { ZerexaMetro.err(s, "用法: /metro map <线id>"); return; }
        MetroModel.Line line = store().lines.get(args[1].toLowerCase());
        if (line == null) { ZerexaMetro.err(s, "线路不存在"); return; }
        List<MetroModel.Station> sts = line.stations(store());
        int size = Math.min(54, ((sts.size() + 8) / 9) * 9);
        if (size == 0) { ZerexaMetro.err(s, "线路暂无车站"); return; }
        var inv = org.bukkit.Bukkit.createInventory(null, size,
                plugin.lineComponent(line).append(Component.text(" 线路图", NamedTextColor.WHITE)));
        for (int i = 0; i < sts.size() && i < size; i++) {
            MetroModel.Station st = sts.get(i);
            boolean stops = line.stopsAt(st);
            int best = -1;
            for (Train train : plugin.trains) {
                if (!train.line.id.equals(line.id)) continue;
                int eta = train.etaSeconds(st.id);
                if (eta >= 0 && (best < 0 || eta < best)) best = eta;
            }
            ItemStack item = new ItemStack(stops ? Material.RAIL : Material.GRAY_DYE);
            ItemMeta meta = item.getItemMeta();
            meta.displayName(plugin.stationComponent(st, (i + 1) + ". "));
            meta.lore(List.of(
                    Component.text(stops ? "停靠站" : "快车不停", NamedTextColor.GRAY),
                    Component.text(best < 0 ? "暂无列车" : "下一班约 " + best + " 秒",
                            NamedTextColor.GREEN),
                    Component.text(st.nation.isBlank() ? "" : "国家 " + st.nation,
                            NamedTextColor.DARK_GRAY)));
            item.setItemMeta(meta);
            inv.setItem(i, item);
        }
        p.openInventory(inv);
    }

    private void board(CommandSender s, String[] args) {
        if (!admin(s) || args.length < 3) {
            if (args.length < 3) ZerexaMetro.err(s, "用法: /metro board <站id> <线id> (看着墙)");
            return;
        }
        Player p = player(s); if (p == null) return;
        MetroModel.Station st = store().stations.get(args[1].toLowerCase());
        MetroModel.Line line = store().lines.get(args[2].toLowerCase());
        if (st == null || line == null) { ZerexaMetro.err(s, "车站或线路不存在"); return; }
        RayTraceResult ray = p.rayTraceBlocks(6);
        if (ray == null || ray.getHitBlock() == null || ray.getHitBlockFace() == null
                || ray.getHitBlockFace() == BlockFace.UP || ray.getHitBlockFace() == BlockFace.DOWN) {
            ZerexaMetro.err(s, "请看着一面墙执行"); return;
        }
        Block target = ray.getHitBlock().getRelative(ray.getHitBlockFace());
        target.setType(Material.OAK_WALL_SIGN);
        if (target.getBlockData() instanceof WallSign ws) {
            ws.setFacing(ray.getHitBlockFace());
            target.setBlockData(ws);
        }
        MetroModel.Board b = new MetroModel.Board();
        b.stationId = st.id; b.lineId = line.id; b.world = target.getWorld().getName();
        b.x = target.getX(); b.y = target.getY(); b.z = target.getZ();
        store().boards.removeIf(old -> old.key().equals(b.key()));
        store().boards.add(b);
        store().saveAsync();
        plugin.updateBoards();
        ZerexaMetro.msg(s, st.name + " 发车牌已生成, 每 30 秒自动刷新下一班车");
    }

    private void reload(CommandSender s) {
        if (!admin(s)) return;
        plugin.removeTrains(null);
        plugin.reloadConfig();
        store().load();
        ZerexaMetro.msg(s, "已重载: " + store().lines.size() + " 条线路, "
                + store().stations.size() + " 座车站 (列车已撤除, 需重新发车)");
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender s, @NotNull Command cmd,
                                      @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) return filter(List.of("list", "help", "station", "line", "train",
                "sign", "gate", "ticket", "reload", "next", "map", "board"), args[0]);
        if (args.length == 2) {
            return switch (args[0].toLowerCase()) {
                case "station" -> filter(List.of("create", "list", "delete", "setnation"), args[1]);
                case "line" -> filter(List.of("create", "list", "addstation", "addpoint", "nodes", "set", "delete"), args[1]);
                case "train" -> filter(List.of("spawn", "remove", "list"), args[1]);
                case "gate" -> filter(List.of("create", "list", "delete"), args[1]);
                case "ticket" -> filter(List.of("buy"), args[1]);
                case "sign" -> filter(new ArrayList<>(store().stations.keySet()), args[1]);
                default -> List.of();
            };
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("line")
                && List.of("addstation", "addpoint", "nodes", "set", "delete").contains(args[1].toLowerCase()))
            return filter(new ArrayList<>(store().lines.keySet()), args[2]);
        if (args.length == 4 && args[0].equalsIgnoreCase("line") && args[1].equalsIgnoreCase("addstation"))
            return filter(new ArrayList<>(store().stations.keySet()), args[3]);
        if (args.length == 4 && args[0].equalsIgnoreCase("line") && args[1].equalsIgnoreCase("set"))
            return filter(List.of("speed", "dwell", "cars", "fare", "loop", "nation", "autotrains"), args[3]);
        if (args.length == 3 && args[0].equalsIgnoreCase("train"))
            return filter(new ArrayList<>(store().lines.keySet()), args[2]);
        return List.of();
    }

    static List<String> filter(List<String> options, String prefix) {
        return options.stream().filter(o -> o.toLowerCase().startsWith(prefix.toLowerCase())).toList();
    }
}
