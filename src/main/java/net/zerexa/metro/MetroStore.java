package net.zerexa.metro;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** 线路/车站/闸机数据: metro-data.yml, 可手改后 /metro reload。 */
public final class MetroStore {
    private final ZerexaMetro plugin;
    private final File file;
    public final Map<String, MetroModel.Station> stations = new ConcurrentHashMap<>();
    public final Map<String, MetroModel.Line> lines = new ConcurrentHashMap<>();
    public final List<MetroModel.Gate> gates = new CopyOnWriteArrayList<>();
    public final List<MetroModel.Board> boards = new CopyOnWriteArrayList<>();

    public MetroStore(ZerexaMetro plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "metro-data.yml");
    }

    public synchronized void load() {
        stations.clear(); lines.clear(); gates.clear(); boards.clear();
        if (!file.exists()) { saveSync(); return; }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection ss = y.getConfigurationSection("stations");
        if (ss != null) for (String id : ss.getKeys(false)) {
            ConfigurationSection s = ss.getConfigurationSection(id);
            if (s == null) continue;
            MetroModel.Station st = new MetroModel.Station();
            st.id = id; st.name = s.getString("name", id); st.nameEn = s.getString("name-en", "");
            st.world = s.getString("world", "world");
            st.x = s.getDouble("x"); st.y = s.getDouble("y"); st.z = s.getDouble("z");
            st.yaw = (float) s.getDouble("yaw");
            st.nation = s.getString("nation", "");
            stations.put(id.toLowerCase(Locale.ROOT), st);
        }
        ConfigurationSection ls = y.getConfigurationSection("lines");
        if (ls != null) for (String id : ls.getKeys(false)) {
            ConfigurationSection s = ls.getConfigurationSection(id);
            if (s == null) continue;
            MetroModel.Line line = new MetroModel.Line();
            line.id = id; line.name = s.getString("name", id); line.nameEn = s.getString("name-en", "");
            line.color = s.getString("color", "red");
            line.loop = s.getBoolean("loop", false);
            line.speed = s.getDouble("speed", plugin.getConfig().getDouble("default-speed", 14));
            line.dwellSeconds = s.getInt("dwell-seconds", plugin.getConfig().getInt("default-dwell-seconds", 8));
            line.cars = s.getInt("cars", plugin.getConfig().getInt("default-cars", 3));
            line.fare = s.getDouble("fare", -1);
            line.nation = s.getString("nation", "");
            line.autoTrains = s.getInt("auto-trains", 0);
            line.stoppingStations.addAll(s.getStringList("stopping-stations"));
            line.trainType = s.getString("train-type", "");
            line.trainScale = s.getDouble("train-scale", 0);
            for (Map<?, ?> m : s.getMapList("nodes")) {
                Object station = m.get("station");
                if (station != null) {
                    line.nodes.add(MetroModel.Node.station(station.toString()));
                } else {
                    MetroModel.Node n = new MetroModel.Node();
                    n.x = num(m, "x"); n.y = num(m, "y"); n.z = num(m, "z");
                    line.nodes.add(n);
                }
            }
            lines.put(id.toLowerCase(Locale.ROOT), line);
        }
        for (Map<?, ?> m : y.getMapList("boards")) {
            MetroModel.Board b = new MetroModel.Board();
            b.stationId = str(m, "station"); b.lineId = str(m, "line"); b.world = str(m, "world");
            b.x = (int) num(m, "x"); b.y = (int) num(m, "y"); b.z = (int) num(m, "z");
            boards.add(b);
        }
        for (Map<?, ?> m : y.getMapList("gates")) {
            MetroModel.Gate g = new MetroModel.Gate();
            g.stationId = str(m, "station"); g.world = str(m, "world");
            g.x = (int) num(m, "x"); g.y = (int) num(m, "y"); g.z = (int) num(m, "z");
            gates.add(g);
        }
    }

    private static String str(Map<?, ?> m, String k) { Object v = m.get(k); return v == null ? "" : v.toString(); }
    private static double num(Map<?, ?> m, String k) { Object v = m.get(k); return v instanceof Number n ? n.doubleValue() : 0; }

    public void saveAsync() {
        plugin.getServer().getAsyncScheduler().runNow(plugin, t -> saveSync());
    }

    public synchronized void saveSync() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "ZerexaMetro 线路数据 - 可用 /metro 命令编辑, 也可手改后 /metro reload",
                "stations: 车站 (name 中文名, name-en 英文名, x/y/z 停车点, nation 国家代码)",
                "lines: 线路 (color 颜色名或 #RRGGBB, loop 环线, speed 格/秒, dwell-seconds 停站秒,",
                "       cars 编组节数, fare 票价 -1=默认, nation 所属国家, auto-trains 启动自动发车数,",
                "       nodes 节点顺序: {station: 车站id} 或 {x: , y: , z: } 途经点)"));
        for (MetroModel.Station st : stations.values()) {
            String b = "stations." + st.id;
            y.set(b + ".name", st.name); y.set(b + ".name-en", st.nameEn);
            y.set(b + ".world", st.world);
            y.set(b + ".x", st.x); y.set(b + ".y", st.y); y.set(b + ".z", st.z); y.set(b + ".yaw", st.yaw);
            y.set(b + ".nation", st.nation);
        }
        for (MetroModel.Line line : lines.values()) {
            String b = "lines." + line.id;
            y.set(b + ".name", line.name); y.set(b + ".name-en", line.nameEn);
            y.set(b + ".color", line.color); y.set(b + ".loop", line.loop);
            y.set(b + ".speed", line.speed); y.set(b + ".dwell-seconds", line.dwellSeconds);
            y.set(b + ".cars", line.cars); y.set(b + ".fare", line.fare);
            y.set(b + ".nation", line.nation); y.set(b + ".auto-trains", line.autoTrains);
            y.set(b + ".stopping-stations", new ArrayList<>(line.stoppingStations));
            y.set(b + ".train-type", line.trainType);
            y.set(b + ".train-scale", line.trainScale);
            y.set(b + ".nodes", line.nodes.stream().map(n -> {
                Map<String, Object> m = new LinkedHashMap<>();
                if (n.isStation()) m.put("station", n.stationId);
                else { m.put("x", n.x); m.put("y", n.y); m.put("z", n.z); }
                return m;
            }).toList());
        }
        y.set("boards", boards.stream().map(bd -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("station", bd.stationId); m.put("line", bd.lineId); m.put("world", bd.world);
            m.put("x", bd.x); m.put("y", bd.y); m.put("z", bd.z);
            return m;
        }).toList());
        y.set("gates", gates.stream().map(g -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("station", g.stationId); m.put("world", g.world);
            m.put("x", g.x); m.put("y", g.y); m.put("z", g.z);
            return m;
        }).toList());
        try {
            file.getParentFile().mkdirs();
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("保存 metro-data.yml 失败: " + e.getMessage());
        }
    }
}
