package net.zerexa.metro;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.zerexa.nations.NationsAPI;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Minecart;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/** 一列自动列车: 沿线路折线运行, 站站停, 终点折返 (环线循环)。 */
public final class Train {
    private final ZerexaMetro plugin;
    public final MetroModel.Line line;
    public final MetroModel.Path path;
    public final List<Minecart> cars = new ArrayList<>();
    // 真实列车模型 (ItemDisplay): 每节车体 1 + 车门 4 组 (左右侧 x 滑动方向)
    public final List<ItemDisplay> bodyDisplays = new ArrayList<>();
    public final List<ItemDisplay[]> doorDisplays = new ArrayList<>();
    private double doorOpen = 0; // 0 关 1 开

    public String trainType() {
        return line.effectiveTrainType(plugin.getConfig().getString("default-train-type", "sp1900"));
    }
    public double trainScale() {
        return line.trainScale > 0 ? line.trainScale
                : plugin.getConfig().getDouble("train-scale", 1.0);
    }
    public boolean hasModel() { return !"none".equals(trainType()); }
    public double carSpacing() {
        return line.carriageLength(plugin.getConfig().getString("default-train-type", "sp1900"),
                plugin.getConfig().getDouble("train-scale", 1.0)) + 0.5;
    }
    public final BossBar bossBar;

    private double s;              // 车头弧长位置
    private int direction = 1;
    private double speed = 0;      // 格/秒
    private int dwellTicks = 0;    // >0 停站中
    private int currentStation = 0; // stationList 下标 (停靠/刚离开)
    private boolean removed = false;
    private volatile String cachedStatus = "发车中";
    private volatile java.util.List<Player> cachedRiders = List.of();

    public Train(ZerexaMetro plugin, MetroModel.Line line, int startStationIndex) {
        this.plugin = plugin;
        this.line = line;
        this.path = MetroModel.Path.build(line, plugin.store);
        this.currentStation = Math.max(0, Math.min(startStationIndex, path.stationList.size() - 1));
        this.s = path.stationS.get(currentStation);
        if (!path.loop && currentStation == path.stationList.size() - 1) direction = -1;
        this.dwellTicks = line.dwellSeconds * 20;
        this.bossBar = BossBar.bossBar(Component.text(line.name), 1f,
                BossBar.Color.WHITE, BossBar.Overlay.PROGRESS);
    }

    private final java.util.Set<Long> ticketChunks = new java.util.HashSet<>();

    public boolean spawn() {
        if (!path.valid() || path.world == null) return false;
        // 沿线区块加插件票据保持加载 (无人区列车也能运行), 异步加载后在区域线程生成
        java.util.Set<Long> chunks = new java.util.HashSet<>();
        for (double d = 0; d <= path.totalLength; d += 8) {
            Vector v = path.pointAt(d);
            chunks.add(((long) (v.getBlockX() >> 4) << 32) | ((v.getBlockZ() >> 4) & 0xffffffffL));
        }
        for (long key : chunks) {
            int cx = (int) (key >> 32), cz = (int) key;
            ticketChunks.add(key);
            Location chunkLoc = new Location(path.world, cx * 16 + 8, 64, cz * 16 + 8);
            plugin.getServer().getRegionScheduler().run(plugin, chunkLoc, task ->
                    path.world.addPluginChunkTicket(cx, cz, plugin));
            path.world.getChunkAtAsync(cx, cz, true);
        }
        Location at = carLocation(0);
        path.world.getChunkAtAsync(at, true).thenAccept(chunk ->
                plugin.getServer().getRegionScheduler().run(plugin, at, task -> spawnCars()));
        return true;
    }

    private void spawnCars() {
        if (removed || !cars.isEmpty()) return;
        for (int idx = 0; idx < Math.max(1, line.cars); idx++) {
            final int i = idx;
            Location loc = carLocation(i);
            Minecart cart = path.world.spawn(loc, Minecart.class, c -> {
                c.setGravity(false);
                c.setInvulnerable(true);
                c.setPersistent(false);
                c.setMaxSpeed(Math.max(0.6, line.speed / 20.0 * 1.6));
                c.setDerailedVelocityMod(new Vector(1, 1, 1));
                c.setFlyingVelocityMod(new Vector(1, 1, 1));
                c.customName(plugin.lineComponent(line)
                        .append(Component.text(i == 0 ? " 列车" : " " + (i + 1) + "车", NamedTextColor.WHITE)));
                c.setCustomNameVisible(false);
                if (hasModel()) c.setInvisible(true); // 模型车体替代矿车外观, 矿车仅作座位
                c.getPersistentDataContainer().set(ZerexaMetro.TRAIN_KEY,
                        org.bukkit.persistence.PersistentDataType.STRING, line.id);
            });
            cars.add(cart);
            if (hasModel()) spawnDisplays(i);
        }
        announceStation(path.stationList.get(currentStation), true);
    }

    private Location carLocation(int carIndex) {
        double carS = s - direction * carIndex * carSpacing();
        Vector v = path.pointAt(carS);
        Vector ahead = path.pointAt(carS + direction * 1.0);
        Location loc = new Location(path.world, v.getX(), v.getY(), v.getZ());
        Vector dir = ahead.subtract(v);
        if (dir.lengthSquared() > 0.0001) loc.setDirection(dir);
        return loc;
    }

    public List<Player> passengers() {
        List<Player> out = new ArrayList<>();
        for (Minecart c : cars)
            for (var e : c.getPassengers()) if (e instanceof Player p) out.add(p);
        return out;
    }

    private int nextStationIndex() {
        int n = path.stationList.size();
        // 快车: 跳过不停站 (终点站必停)
        for (int step = 1; step <= n; step++) {
            int idx;
            if (path.loop) idx = ((currentStation + direction * step) % n + n) % n;
            else {
                idx = currentStation + direction * step;
                if (idx < 0 || idx >= n) return currentStation + direction; // 终点折返信号
            }
            boolean terminus = !path.loop && (idx == 0 || idx == n - 1);
            if (terminus || line.stopsAt(path.stationList.get(idx))) return idx;
        }
        return currentStation;
    }

    /** 预计到达指定站的秒数 (含停站), -1 = 本列车不停该站/方向不对。 */
    public int etaSeconds(String stationId) {
        int n = path.stationList.size();
        int target = -1;
        for (int i = 0; i < n; i++)
            if (path.stationList.get(i).id.equalsIgnoreCase(stationId)) target = i;
        if (target < 0 || !line.stopsAt(path.stationList.get(target))) return -1;
        double dist;
        if (path.loop) {
            double d = direction > 0 ? path.stationS.get(target) - s : s - path.stationS.get(target);
            dist = ((d % path.totalLength) + path.totalLength) % path.totalLength;
        } else {
            dist = direction > 0 ? path.stationS.get(target) - s : s - path.stationS.get(target);
            if (dist < -1) return -1; // 已过站且非环线
            dist = Math.max(0, dist);
        }
        double avgSpeed = Math.max(4, line.speed * 0.7);
        int stopsBetween = 0;
        for (int i = 0; i < n; i++) {
            if (!line.stopsAt(path.stationList.get(i))) continue;
            double sd = direction > 0 ? path.stationS.get(i) - s : s - path.stationS.get(i);
            if (path.loop) sd = ((sd % path.totalLength) + path.totalLength) % path.totalLength;
            if (sd > 1 && sd < dist) stopsBetween++;
        }
        return (int) Math.round(dist / avgSpeed + stopsBetween * line.dwellSeconds
                + (dwellTicks > 0 ? dwellTicks / 20.0 : 0));
    }

    public MetroModel.Station nearestStation() {
        MetroModel.Station best = null; double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < path.stationList.size(); i++) {
            double d = Math.abs(path.stationS.get(i) - s);
            if (path.loop) d = Math.min(d, path.totalLength - d);
            if (d < bestDist) { bestDist = d; best = path.stationList.get(i); }
        }
        return best;
    }

    public int stationIndexOf(String stationId) {
        for (int i = 0; i < path.stationList.size(); i++)
            if (path.stationList.get(i).id.equalsIgnoreCase(stationId)) return i;
        return -1;
    }

    private double distanceToNextStation() {
        int next = nextStationIndex();
        if (next < 0 || next >= path.stationList.size()) return Double.MAX_VALUE;
        double target = path.stationS.get(next);
        if (path.loop) {
            double d = direction > 0 ? target - s : s - target;
            return ((d % path.totalLength) + path.totalLength) % path.totalLength;
        }
        return Math.abs(target - s);
    }

    /** 每 tick 调用 (全局调度器; 实体操作转到列车所在区域线程)。 */
    public void tick() {
        if (removed || cars.isEmpty()) return;
        Minecart head = cars.get(0);
        if (!head.isValid()) { remove(); return; }
        Location loc = head.getLocation();
        plugin.getServer().getRegionScheduler().run(plugin, loc, task -> tickOnRegion());
    }

    private void tickOnRegion() {
        if (removed || cars.isEmpty()) return;
        cachedRiders = passengers();
        MetroModel.Station curSt = path.stationList.get(currentStation);
        cachedStatus = line.name + " · " + (dwellTicks > 0 ? "停靠 " + curSt.name
                : "运行中 " + String.format("%.0f", speed * 3.6) + "km/h")
                + " · 乘客 " + cachedRiders.size();
        double accel = plugin.getConfig().getDouble("acceleration", 2.5);
        if (dwellTicks > 0) {
            dwellTicks--;
            speed = 0;
            if (dwellTicks == 20) { // 关门提示
                for (Player p : passengers()) {
                    p.sendActionBar(Component.text("车门即将关闭", NamedTextColor.YELLOW));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.7f, 1.2f);
                }
            }
            if (dwellTicks == 0) depart();
        } else {
            double dist = distanceToNextStation();
            double brakeSpeed = Math.sqrt(2 * accel * Math.max(0, dist - 0.3));
            double targetSpeed = Math.min(line.speed, brakeSpeed);
            if (speed < targetSpeed) speed = Math.min(targetSpeed, speed + accel / 20.0);
            else speed = Math.max(targetSpeed, speed - accel / 20.0);
            double step = speed / 20.0;
            if (dist <= Math.max(step, 0.35) && speed < 2.0) {
                arrive();
            } else {
                s += direction * step;
                if (!path.loop) s = Math.max(0, Math.min(path.totalLength, s));
            }
        }
        moveCars();
        updateDisplays();
        updateBossBar();
    }

    private void depart() {
        int next = nextStationIndex();
        if (next < 0 || next >= path.stationList.size()) { // 终点折返
            direction = -direction;
            next = nextStationIndex();
        }
        MetroModel.Station from = path.stationList.get(currentStation);
        MetroModel.Station to = path.stationList.get(next);
        // 跨境段: 无入境资格乘客请下车 (与国家插件联动)
        NationsAPI api = NationsAPI.instance();
        if (api != null && to.nation != null && !to.nation.isBlank()
                && !to.nation.equalsIgnoreCase(from.nation == null ? "" : from.nation)) {
            for (Player p : passengers()) {
                NationsAPI.EntryResult entry = api.canEnter(p.getUniqueId(), to.nation);
                if (entry == NationsAPI.EntryResult.DENIED
                        || entry == NationsAPI.EntryResult.BANNED
                        || entry == NationsAPI.EntryResult.WAR) {
                    p.leaveVehicle();
                    p.teleportAsync(from.location());
                    p.sendMessage(Component.text("[边检] ", NamedTextColor.RED).append(Component.text(
                            "下一站进入 " + to.nation + " 境内, 你无该国国籍/有效签证, 已请下车。"
                                    + " 申请: /visa apply " + to.nation + " 旅游", NamedTextColor.WHITE)));
                }
            }
        }
        for (Player p : passengers()) {
            p.sendActionBar(plugin.stationComponent(to, "下一站: "));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.0f);
        }
    }

    private void arrive() {
        int next = nextStationIndex();
        if (next < 0 || next >= path.stationList.size()) next = currentStation;
        currentStation = next;
        s = path.stationS.get(currentStation);
        speed = 0;
        dwellTicks = line.dwellSeconds * 20;
        // 随机运营延误
        double chance = plugin.getConfig().getDouble("disruption-chance", 0.05);
        if (chance > 0 && Math.random() < chance) {
            int extra = 5 + (int) (Math.random() * 16);
            dwellTicks += extra * 20;
            for (Player p : passengers())
                p.sendMessage(Component.text("[地铁] ", NamedTextColor.YELLOW).append(Component.text(
                        line.name + " 因运营调整延误约 " + extra + " 秒, 敬请谅解", NamedTextColor.WHITE)));
        }
        MetroModel.Station station = path.stationList.get(currentStation);
        // 入境盖章 (跨境到达)
        NationsAPI api = NationsAPI.instance();
        if (api != null && station.nation != null && !station.nation.isBlank()) {
            for (Player p : passengers())
                api.recordEntry(p.getUniqueId(), station.nation, "metro:" + line.id + "@" + station.id);
        }
        announceStation(station, false);
        if (!path.loop && (currentStation == 0 || currentStation == path.stationList.size() - 1)) {
            // 终点站: 停站后折返 (depart 中处理方向)
            for (Player p : passengers())
                p.sendActionBar(Component.text("终点站 " + station.name + ", 请下车或等候折返",
                        NamedTextColor.YELLOW));
        }
    }

    private void announceStation(MetroModel.Station station, boolean spawning) {
        for (Player p : passengers()) {
            p.showTitle(net.kyori.adventure.title.Title.title(
                    plugin.stationComponent(station, ""),
                    Component.text(line.name + (spawning ? " · 列车到站" : " · 已到站"),
                            NamedTextColor.GRAY),
                    net.kyori.adventure.title.Title.Times.times(
                            java.time.Duration.ofMillis(200), java.time.Duration.ofSeconds(2),
                            java.time.Duration.ofMillis(400))));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.5f);
        }
        // 站台附近玩家也收到报站
        Location loc = station.location();
        if (loc != null) {
            for (Player p : loc.getWorld().getNearbyPlayers(loc, 24)) {
                if (passengers().contains(p)) continue;
                p.sendActionBar(Component.text("[" + line.name + "] ", plugin.lineColor(line))
                        .append(plugin.stationComponent(station, "列车到达 ")));
            }
        }
    }

    private ItemDisplay spawnDisplay(String itemModel, Location loc) {
        ItemStack item = new ItemStack(Material.PAPER);
        var meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("zerexa", itemModel));
        item.setItemMeta(meta);
        return path.world.spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setBillboard(Display.Billboard.FIXED);
            d.setPersistent(false);
            d.setInterpolationDuration(2);
            d.setTeleportDuration(2);
            d.setViewRange(8f);
            d.getPersistentDataContainer().set(ZerexaMetro.TRAIN_KEY,
                    org.bukkit.persistence.PersistentDataType.STRING, line.id);
            float sc = (float) trainScale();
            d.setTransformation(new org.bukkit.util.Transformation(
                    new org.joml.Vector3f(0, 0, 0),
                    new org.joml.Quaternionf(),
                    new org.joml.Vector3f(sc, sc, sc),
                    new org.joml.Quaternionf()));
        });
    }

    private void spawnDisplays(int carIndex) {
        Location loc = displayLocation(carIndex, 0);
        bodyDisplays.add(spawnDisplay("train_" + trainType() + "_body", loc));
        ItemDisplay[] doors = new ItemDisplay[4];
        String[] parts = {"door_lp", "door_lm", "door_rp", "door_rm"};
        for (int k = 0; k < 4; k++)
            doors[k] = spawnDisplay("train_" + trainType() + "_" + parts[k], loc);
        doorDisplays.add(doors);
    }

    /** 模型中心位置: 车厢中心沿路径, 高度使车底贴近轨道面。 */
    private Location displayLocation(int carIndex, double alongOffset) {
        double carS = s - direction * carIndex * carSpacing()
                - direction * (carSpacing() - 0.5) / 2 + alongOffset;
        Vector v = path.pointAt(carS);
        Vector ahead = path.pointAt(carS + direction * 1.0);
        Location loc = new Location(path.world, v.getX(),
                v.getY() + 0.75 * trainScale(), v.getZ());
        Vector dir = ahead.subtract(v);
        if (dir.lengthSquared() > 0.0001) loc.setDirection(dir);
        // 模型车头朝 +z, 方向为 -1 时模型需转 180 度使车头朝行进方向
        if (direction < 0) loc.setYaw(loc.getYaw() + 180);
        return loc;
    }

    private void updateDisplays() {
        if (!hasModel()) return;
        double target = dwellTicks > 20 ? 1.0 : 0.0; // 停站开门, 关门提示后关闭
        doorOpen += Math.max(-0.05, Math.min(0.05, target - doorOpen));
        for (int i = 0; i < bodyDisplays.size(); i++) {
            ItemDisplay body = bodyDisplays.get(i);
            if (body.isValid()) body.teleportAsync(displayLocation(i, 0));
            if (i < doorDisplays.size()) {
                ItemDisplay[] doors = doorDisplays.get(i);
                double slide = 0.85 * trainScale() * doorOpen;
                double[] offsets = {slide, -slide, slide, -slide};
                for (int k = 0; k < 4; k++) {
                    if (doors[k] != null && doors[k].isValid())
                        doors[k].teleportAsync(displayLocation(i, direction * offsets[k]));
                }
            }
        }
    }

    private void moveCars() {
        for (int i = 0; i < cars.size(); i++) {
            Minecart cart = cars.get(i);
            if (!cart.isValid()) continue;
            Location target = carLocation(i);
            Location cur = cart.getLocation();
            Vector delta = target.toVector().subtract(cur.toVector());
            if (delta.length() > 4) { // 脱节时直接拉回 (如区块卸载后)
                cart.teleportAsync(target);
            } else {
                cart.setVelocity(delta); // 每 tick 位移 = delta, 平滑贴合路径
                cart.setRotation(target.getYaw(), 0);
            }
        }
    }

    private void updateBossBar() {
        List<Player> riders = passengers();
        List<Player> viewers = new ArrayList<>();
        for (var v : bossBar.viewers()) if (v instanceof Player p) viewers.add(p);
        for (Player viewer : viewers) {
            if (!riders.contains(viewer)) viewer.hideBossBar(bossBar);
        }
        if (riders.isEmpty()) return;
        Component title;
        float progress;
        if (dwellTicks > 0) {
            MetroModel.Station cur = path.stationList.get(currentStation);
            int next = nextStationIndex();
            String nextName = (next >= 0 && next < path.stationList.size())
                    ? path.stationList.get(next).name : "终点";
            title = plugin.stationComponent(cur, "")
                    .append(Component.text(" 停站中 · 下一站 " + nextName, NamedTextColor.GRAY));
            progress = 1f - (float) dwellTicks / Math.max(1, line.dwellSeconds * 20);
        } else {
            int next = nextStationIndex();
            MetroModel.Station to = (next >= 0 && next < path.stationList.size())
                    ? path.stationList.get(next) : path.stationList.get(currentStation);
            title = plugin.stationComponent(to, "下一站: ")
                    .append(Component.text("  " + String.format("%.0f", speed * 3.6) + " km/h",
                            NamedTextColor.GRAY));
            double dist = distanceToNextStation();
            progress = (float) Math.max(0, Math.min(1, 1 - dist / 200.0));
        }
        bossBar.name(title);
        bossBar.progress(Math.max(0f, Math.min(1f, progress)));
        for (Player p : riders) p.showBossBar(bossBar);
    }

    public void remove() {
        if (removed) return;
        removed = true;
        for (Player p : cachedRiders) p.hideBossBar(bossBar);
        for (Minecart c : cars) {
            // Folia: 实体操作须在其实体调度器上
            c.getScheduler().run(plugin, task -> { c.eject(); c.remove(); }, null);
        }
        cars.clear();
        for (ItemDisplay d : bodyDisplays)
            d.getScheduler().run(plugin, task -> d.remove(), null);
        bodyDisplays.clear();
        for (ItemDisplay[] doors : doorDisplays)
            for (ItemDisplay d : doors)
                if (d != null) d.getScheduler().run(plugin, task -> d.remove(), null);
        doorDisplays.clear();
        if (path.world != null) {
            for (long key : ticketChunks) {
                int cx = (int) (key >> 32), cz = (int) key;
                Location chunkLoc = new Location(path.world, cx * 16 + 8, 64, cz * 16 + 8);
                plugin.getServer().getRegionScheduler().run(plugin, chunkLoc, task ->
                        path.world.removePluginChunkTicket(cx, cz, plugin));
            }
        }
        ticketChunks.clear();
    }

    public boolean isRemoved() { return removed; }
    public String status() { return cachedStatus; }
}
