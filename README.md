# 拾页 · 说明书库

[正式版开发计划](docs/开发计划.md) · [阶段记录](docs/阶段记录.md) · [正式版工程说明](docs/正式版工程说明.md) · [接口草案](api/openapi.yaml)

正式版面向单人、多设备使用，采用 [Vue 3 前端](web/)和 [Spring Boot 后端](server/)。PostgreSQL 保存业务数据，RustFS 存储文件。[第六批开发](docs/阶段记录.md#batch06)已补齐配套备份、隔离恢复和版本回退编码。[S1](docs/evidence/S1/验证报告.md)、[S2、S3](docs/evidence/S2-S3/验证报告.md)、[S4](docs/evidence/S4/验证报告.md)、[S5](docs/evidence/S5/验证报告.md) 和 [S6](docs/evidence/S6/验证报告.md) 已通过隔离验收，尚未切换正式数据。详见[本机连接配置](docs/正式版工程说明.md#local)、[工程入口](docs/正式版工程说明.md#scripts)、[阅读与续传说明](docs/正式版工程说明.md#reading)、[原型迁移](docs/原型数据迁移.md)和[备份与恢复](docs/备份与恢复.md)。

原型的「存储信息 → 准备导出」与正式版的「RustFS 存储 → 迁移原型资料」构成手动迁移入口。请参阅[原型数据迁移说明](docs/原型数据迁移.md)，保留原浏览器和原件。现有历史原型 ZIP 不含新增的导出功能。

## 离线原型

下文适用于根目录原型。原型与正式工程分别维护，当前不会自动同步数据。

用 Chrome 或 Edge 打开 [index.html](index.html) 即可体验。图标、插画、PDF 和演示视频均在项目内，无需安装依赖或连接互联网。拷贝时请保留目录结构。

[桌面首页](output/desktop.png) · [手机首页](output/mobile.png) · [添加资料](output/add.png) · [图片阅读器](output/reader.png) · [18 秒操作演示](assets/demo/demo.mp4)

## 先试一遍

1. 在首页按 `/` 聚焦搜索框，输入「咖啡机」或「ECOV311」。搜索会匹配名称、品牌、型号、分类和自行上传的文件名。
2. 点击卡片底部的「图片」标签，使用缩略图、左右方向键或手机横滑翻页。右下角可缩放，点百分比复位。点击上方 PDF 和视频标签切换资料。
3. 在「物品分类」旁点击加号，新增或更名分类。已有物品的分类需先把物品移走才能删除。
4. 点击「添加说明书」，可以混选 PDF、照片、视频，或分批添加。用文件右侧箭头排好照片顺序再保存。未选封面时，优先使用第一张照片。
5. 点击星星加入收藏，点击卡片的「…」编辑、补页或删除。点击左下角「RustFS 存储」查看演示环境的实际存储方式。

12 张设备卡片使用示意图和样例型号，封面与实物可能不同。内置卡片按格式共用同一套拾页操作指南，供测试预览，不能用作设备操作依据。PDF 和视频是否能在页面内打开取决于浏览器，预览窗口提供原文件下载。

## 如何修改设计

| 想调整的部分 | 编辑位置 |
| --- | --- |
| 品牌、主标题、搜索提示 | [index.html](index.html) 和 [assets/logo.svg](assets/logo.svg) |
| 主色、背景、卡片间距 | [styles.css](styles.css) 顶部的 `--green`、`--bg`、`--gap` |
| 卡片列数、侧栏、手机布局 | [styles.css](styles.css) 的 `#shelf`、`--side` 和末尾的媒体查询 |
| 首页插画与设备封面 | [assets/home.webp](assets/home.webp) 和 [assets/covers](assets/covers) |
| 初始分类、设备名、品牌、型号 | [library.js](library.js) 的 `categories` 与 `samples` |
| 卡片、资料预览、编辑表单 | [app.js](app.js) 的 `card`、`displayFile`、`editDialog` |
| 示例说明书的排版与文案 | [assets/demo/guide.html](assets/demo/guide.html)，修改后需重新导出 PDF 与各页 JPG |

默认主题采用松绿色 `#29785a`、薄荷绿 `#e6f3ea` 和浅灰绿 `#f8faf7`。PDF、图片和视频分别用红、绿、蓝标识。图标来自 Lucide，许可见 [lucide-license.txt](assets/lucide-license.txt)。

首次运行时加载示例数据。保存过操作后，页面优先读取当前浏览器已有的数据。修改默认示例后可用新的浏览器配置或无痕窗口检查效果，避免覆盖原有资料。

## 存储边界与后续接入

当前是前端交互原型。同一设备下的资料组成一个有序文件列表。文件和元数据通过 [library.js](library.js) 的 `storage` 对象存入浏览器 IndexedDB。浏览器禁用持久存储时，页面提示「临时演示模式」，刷新即丢失修改。清除浏览器数据或更换访问地址可能导致原记录不可见。请保留文件原件。

原型未启动局域网服务，未连接 RustFS。后续可以把 `storage.load`、`storage.get`、`storage.save` 替换为对局域网后端的调用。后端管理设备、分类、文件标识和页序，RustFS 保存封面和资料原件。大视频可让播放器通过后端提供的流式地址访问，避免把整段视频读入浏览器内存。

## 分类图标与物品使用记录

- [管理分类](output/categories.png) 中有 35 个可选图标。点击现有分类左侧的图标或铅笔可以同时修改图标和名称。
- [添加与编辑说明书](output/add.png) 支持选填购买日期、购买价格（人民币元）和保修到期日期。购买当天为 0 天，按本地日历计算。保修到期日当天仍在保修期内。未填写购买日期时不推算服役天数。
- 卡片「…」菜单中选择[设为退役](output/retire.png)，可指定购买日至今天之间的日期和退役原因。退役后天数冻结，仍可查看资料。编辑说明书可修正日期及原因。
- 选择「恢复在役」后清除当前退役日期与原因，按原购买日期计算到今天，包含退役期间。此原型不保存历次退役历史。
- 旧记录的购买与保修信息默认为空，通过编辑补填。浏览器本地已保存的数据不包含在源码压缩包里。


## 主题控件

[日期选择器](output/calendar.png) · [分类下拉框](output/dropdown.png) · [手机日期选择器](output/mobile-calendar.png)

点击日历顶部的年份或月份可快速跳转。方向键移动选择，回车确认，Esc 关闭。日期范围沿用购买、保修和退役表单的约束。下拉菜单与滚动条的配色和尺寸见 [controls.css](controls.css)，选择器逻辑见 [controls.js](controls.js)。系统自动隐藏滚动条时，滑动后才会看到滑块。内嵌 PDF 阅读器由浏览器控制。
