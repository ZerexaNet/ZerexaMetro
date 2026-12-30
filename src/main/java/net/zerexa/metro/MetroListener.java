package net.zerexa.metro;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

public final class MetroListener implements Listener {
    private final ZerexaMetro plugin;
    public MetroListener(ZerexaMetro plugin) { this.plugin = plugin; }

    /** 上车收票价。 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (!(event.getEntered() instanceof Player player)) return;
        if (!(event.getVehicle() instanceof Minecart cart)) return;
        String lineId = cart.getPersistentDataContainer()
                .get(ZerexaMetro.TRAIN_KEY, PersistentDataType.STRING);
        if (lineId == null) return;
        MetroModel.Line line = plugin.store.lines.get(lineId.toLowerCase());
        // 容量检查
        int capacity = plugin.getConfig().getInt("capacity-per-car", 8);
        if (capacity > 0 && cart.getPassengers().size() >= capacity) {
            event.setCancelled(true);
            ZerexaMetro.err(player, "本节车厢已满员, 请换一节或等下一班");
            return;
        }
        Train train = plugin.trains.stream()
                .filter(tr -> tr.cars.contains(cart)).findFirst().orElse(null);
        if ("distance".equalsIgnoreCase(plugin.getConfig().getString("fare-mode", "flat"))) {
            // 距离计价: 记录上车站, 下车结算
            MetroModel.Station entry = train != null ? train.nearestStation() : null;
            plugin.rideRecords.put(player.getUniqueId(),
                    new String[]{lineId, entry != null ? entry.id : ""});
            ZerexaMetro.msg(player, "已上车" + (entry != null ? " (" + entry.name + ")" : "")
                    + ", 下车时按乘坐站数计价");
            return;
        }
        double fare = plugin.fareFor(player, line, null);
        String nation = line != null ? line.nation : "";
        if (!plugin.collectFare(player, fare, (line != null ? line.name : "地铁") + " 车票", nation)) {
            event.setCancelled(true);
        }
    }

    /** 距离计价下车结算。 */
    @EventHandler(ignoreCancelled = true)
    public void onVehicleExit(org.bukkit.event.vehicle.VehicleExitEvent event) {
        if (!(event.getExited() instanceof Player player)) return;
        if (!(event.getVehicle() instanceof Minecart cart)) return;
        String[] record = plugin.rideRecords.remove(player.getUniqueId());
        if (record == null) return;
        MetroModel.Line line = plugin.store.lines.get(record[0].toLowerCase());
        Train train = plugin.trains.stream()
                .filter(tr -> tr.cars.contains(cart)).findFirst().orElse(null);
        MetroModel.Station exit = train != null ? train.nearestStation() : null;
        int stops = 1;
        if (train != null && exit != null && !record[1].isBlank()) {
            int from = train.stationIndexOf(record[1]);
            int to = train.stationIndexOf(exit.id);
            if (from >= 0 && to >= 0) stops = Math.max(1, Math.abs(to - from));
        }
        double fare = plugin.getConfig().getDouble("fare-base", 1.0)
                + plugin.getConfig().getDouble("fare-per-station", 0.5) * stops;
        // 公民折扣/制裁/贸易系数
        double flat = plugin.fareFor(player, line, exit);
        double baseFlat = plugin.getConfig().getDouble("default-fare", 2.0);
        if (baseFlat > 0) fare *= flat / baseFlat;
        fare = Math.round(fare * 100.0) / 100.0;
        String nation = exit != null && !exit.nation.isBlank() ? exit.nation
                : (line != null ? line.nation : "");
        plugin.collectFare(player, fare, "乘坐 " + stops + " 站", nation);
    }

    /** 闸机: 右键注册过的闸机方块, 扣费开门 3 秒。 */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        MetroModel.Gate gate = null;
        for (MetroModel.Gate g : plugin.store.gates) {
            if (g.world.equals(block.getWorld().getName()) && g.x == block.getX()
                    && g.y == block.getY() && g.z == block.getZ()) { gate = g; break; }
        }
        if (gate == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        MetroModel.Station station = plugin.store.stations.get(gate.stationId.toLowerCase());
        double fare = plugin.getConfig().getDouble("gate-fare", 2.0);
        // 公民折扣
        double discounted = plugin.fareFor(player, null, station);
        fare = Math.min(fare, discounted > 0 ? discounted : fare);
        if (!plugin.collectFare(player, fare, (station != null ? station.name : "车站") + " 闸机")) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
            return;
        }
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.6f);
        if (block.getBlockData() instanceof Openable openable) {
            openable.setOpen(true);
            block.setBlockData(openable);
            plugin.getServer().getRegionScheduler().runDelayed(plugin, block.getLocation(), task -> {
                if (block.getBlockData() instanceof Openable o) {
                    o.setOpen(false);
                    block.setBlockData(o);
                }
            }, 60L);
        }
    }

    /** 清理孤儿列车矿车 (服务器重启后残留)。 */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (var entity : event.getChunk().getEntities()) {
            if (!(entity instanceof Minecart cart)) continue;
            if (!cart.getPersistentDataContainer().has(ZerexaMetro.TRAIN_KEY, PersistentDataType.STRING))
                continue;
            boolean active = plugin.trains.stream().anyMatch(t -> t.cars.contains(cart));
            if (!active) cart.remove();
        }
    }
}
