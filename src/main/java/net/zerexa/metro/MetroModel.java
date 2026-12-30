package net.zerexa.metro;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

public final class MetroModel {
    private MetroModel() {}

    public static final class Station {
        public String id; public String name; public String nameEn = "";
        public String world; public double x, y, z; public float yaw;
        public String nation = ""; // 国家代码, 空 = 不设边检/折扣
        public Location location() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x, y, z, yaw, 0);
        }
    }

    /** 线路节点: 车站或途经点 (用于弯道/高架走向)。 */
    public static final class Node {
        public String stationId; // 非空 = 车站节点
        public double x, y, z;   // 途经点坐标 (车站节点忽略)
        public boolean isStation() { return stationId != null && !stationId.isEmpty(); }
        public static Node station(String id) { Node n = new Node(); n.stationId = id; return n; }
        public static Node waypoint(Location l) {
            Node n = new Node(); n.x = l.getX(); n.y = l.getY(); n.z = l.getZ(); return n;
        }
    }

    public static final class Line {
        public String id; public String name; public String nameEn = "";
        public String color = "red"; // NamedTextColor 名或 #RRGGBB
        public boolean loop = false;
        public double speed = 14; public int dwellSeconds = 8; public int cars = 3;
        public double fare = -1; // -1 用全局默认
        public String nation = "";
        public int autoTrains = 0;
        public String trainType = ""; // sp1900/mlr/r211/none, 空=用 config 默认
        public double trainScale = 0; // 0=用 config 默认
        public String effectiveTrainType(String def) {
            return trainType == null || trainType.isBlank() ? def : trainType.toLowerCase();
        }
        public double carriageLength(String defType, double defScale) {
            double base = switch (effectiveTrainType(defType)) {
                case "sp1900", "mlr" -> 21.0;
                case "r211" -> 22.62;
                default -> 3.0;
            };
            double scale = trainScale > 0 ? trainScale : defScale;
            return base * scale;
        }
        public final java.util.List<String> stoppingStations = new ArrayList<>(); // 空=站站停, 非空=快车只停这些站
        public boolean stopsAt(Station s) {
            return stoppingStations.isEmpty()
                    || stoppingStations.stream().anyMatch(id -> id.equalsIgnoreCase(s.id));
        }
        public final List<Node> nodes = new ArrayList<>();

        public List<Station> stations(MetroStore store) {
            List<Station> out = new ArrayList<>();
            for (Node n : nodes) if (n.isStation()) {
                Station s = store.stations.get(n.stationId.toLowerCase());
                if (s != null) out.add(s);
            }
            return out;
        }
    }

    public static final class Board {
        public String stationId; public String lineId;
        public String world; public int x, y, z;
        public String key() { return world + ":" + x + "," + y + "," + z; }
    }

    public static final class Gate {
        public String stationId; public String world; public int x, y, z;
        public String key() { return world + ":" + x + "," + y + "," + z; }
    }

    /** 线路路径: 折线 + 弧长参数化。 */
    public static final class Path {
        public final List<Vector> points = new ArrayList<>();
        public final List<Double> cumulative = new ArrayList<>(); // 每点累计弧长
        public final List<Integer> stationNodeIndex = new ArrayList<>(); // points 下标 -> 车站顺序
        public final List<Double> stationS = new ArrayList<>(); // 各车站弧长位置
        public final List<Station> stationList = new ArrayList<>();
        public double totalLength;
        public boolean loop;
        public World world;

        public static Path build(Line line, MetroStore store) {
            Path p = new Path();
            p.loop = line.loop;
            for (Node n : line.nodes) {
                if (n.isStation()) {
                    Station s = store.stations.get(n.stationId.toLowerCase());
                    if (s == null) continue;
                    Location loc = s.location();
                    if (loc == null) continue;
                    if (p.world == null) p.world = loc.getWorld();
                    p.stationNodeIndex.add(p.points.size());
                    p.stationList.add(s);
                    p.points.add(loc.toVector());
                } else {
                    p.points.add(new Vector(n.x, n.y, n.z));
                }
            }
            if (p.points.size() < 2) return p;
            double acc = 0;
            p.cumulative.add(0.0);
            for (int i = 1; i < p.points.size(); i++) {
                acc += p.points.get(i).distance(p.points.get(i - 1));
                p.cumulative.add(acc);
            }
            if (p.loop) acc += p.points.get(0).distance(p.points.get(p.points.size() - 1));
            p.totalLength = acc;
            for (int idx : p.stationNodeIndex) p.stationS.add(p.cumulative.get(idx));
            return p;
        }

        public boolean valid() { return points.size() >= 2 && stationList.size() >= 2 && totalLength > 0; }

        /** 弧长 s 处的位置 (loop 时取模, 否则钳制)。 */
        public Vector pointAt(double s) {
            if (loop) {
                s = ((s % totalLength) + totalLength) % totalLength;
            } else {
                s = Math.max(0, Math.min(totalLength, s));
            }
            int segCount = loop ? points.size() : points.size() - 1;
            for (int i = 0; i < segCount; i++) {
                double segStart = cumulative.get(i);
                double segEnd = (i + 1 < points.size()) ? cumulative.get(i + 1) : totalLength;
                if (s <= segEnd || i == segCount - 1) {
                    Vector a = points.get(i);
                    Vector b = points.get((i + 1) % points.size());
                    double len = segEnd - segStart;
                    double t = len <= 0 ? 0 : (s - segStart) / len;
                    return a.clone().add(b.clone().subtract(a).multiply(Math.max(0, Math.min(1, t))));
                }
            }
            return points.get(points.size() - 1).clone();
        }
    }
}
