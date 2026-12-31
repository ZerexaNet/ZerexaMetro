# ZerexaMetro

Minecraft 城市轨道交通插件: 线路、车站、自动列车、票价闸机与报站,
仿 MTR 的运营逻辑但以配置为先 (不用铺轨, 列车沿配置折线运行)。
为 Folia / Lophine 26.3 编写 (`folia-supported: true`), Java 25。

同系列国家插件: [ZerexaNations](https://github.com/ZerexaNet/ZerexaNations)
(护照/签证/边检/外交)。两插件联动: 跨境列车边检、公民票价折扣、
制裁加倍、贸易协定八折、票价税入国库、入境盖章。

## 快速建线 (管理员)

1. 站在停车点: `/metro station create <id> <中文名> [英文名]`
2. `/metro line create <id> <中文名> <颜色> [英文名]`
3. 按顺序加站: `/metro line addstation <线id> <站id>`;
   弯道/高架走向处站在线路点上 `/metro line addpoint <线id>` 加途经点
4. `/metro train spawn <线id>` 发车

也可直接编辑 `plugins/ZerexaMetro/metro-data.yml` 后 `/metro reload`。

## 功能

- **真实列车模型**: 内置港铁 SP1900 / MLR、纽约 R211 三种车型
  (模型转换自 MTR mod, MIT 许可, 见资源包 LICENSE-MTR.txt),
  ItemDisplay 渲染真实车体, 停站自动开门动画; `/metro line set <线id> train <车型>`
  切换, `scale` 调缩放 (默认真实尺寸每节约 21 格); 矿车仅作座位隐藏运行
- **自动列车**: 沿折线运行, 加速/减速进站、停站、终点折返、环线;
  沿线区块自动保持加载, 无人区也能运行; 自动维持每线列车数 (补发)
- **快车**: `/metro line set <线id> stopping <站id,站id|all>` 只停指定站
- **报站**: BossBar 双语下一站 + 速度, 到站标题与铃声, 站台附近玩家到站提示;
  站名使用 MetroFont 字体 (见资源包)
- **票价**: 一票制 (上车扣) 或距离计价 (下车按站数结算) 两种模式;
  车票物品、闸机扣费开门、车厢容量限制
- **乘客信息**: `/metro next <站id>` 下一班车预告, `/metro map <线id>` 线路图 GUI,
  `/metro board <站id> <线id>` 动态发车牌 (告示牌自动刷新)
- **站牌**: `/metro sign <站id> [线id]` 生成 MetroFont 双语站牌
- **运营事件**: 随机停站延误并广播 (概率可配)
- **国家联动** (需 ZerexaNations): 车站设所属国家后, 跨境段无签证乘客
  在边境站被请下车, 合法乘客入境盖章; 公民半价/制裁加倍/贸易八折;
  票价税按该国税率入国库

## 图形化界面

`/metro` 无参数 (玩家) 或 `/metro gui` 打开箱子菜单 GUI:
线路列表 → 线路详情 (站点顺序/到站预告/票价/购票)、车站列表 → 车站详情
(各线到站预告)、运行列车、购买车票。站名线名用 MetroFont 渲染。

## 资源包 (MetroFont + 列车模型)

Release 附带的资源包同时包含 MetroFont 字体与三种列车模型。
自行转换其他 MTR 车型: `tools/convert_mtr_model.py` (bbmodel -> 原版物品模型,
车体/车门分离)。

报站与站牌的站名使用 `zerexa:metro` 字体, 需配合资源包:
将 MetroFont (OFL 1.1, https://github.com/hekuo5310/MetroFont) 的
`Metro-Semibold.ttf` 放入资源包 `assets/zerexa/font/metro.ttf`,
并在同目录放 `metro.json`:

```json
{ "providers": [ { "type": "ttf", "file": "zerexa:metro.ttf",
  "shift": [0, 0], "size": 11, "oversample": 4 } ] }
```

在 `server.properties` 设置 `resource-pack` 指向该资源包即可。
不用资源包时在 config 关闭 `use-metro-font`, 站名回退默认字体。

## 配置

见 `src/main/resources/config.yml`: 票价模式与价格、公民折扣、速度、
停站时间、编组、加速度、车厢容量、延误概率、列车维持、MetroFont 开关。
线路数据在 `metro-data.yml`, 字段说明见文件头注释。

## 构建

```bash
# 需要 JDK 25; 先构建 ZerexaNations 并把 jar 放到 libs/
gradle build
```

## 许可证

[Mozilla Public License 2.0](LICENSE)
