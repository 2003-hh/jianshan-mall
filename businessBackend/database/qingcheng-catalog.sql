-- 青橙优选开发库增量。仅在原始演示数据上执行一次；先备份三张目录表。
SET NAMES utf8mb4;
START TRANSACTION;
CREATE TEMPORARY TABLE qc_catalog (
 code VARCHAR(64) PRIMARY KEY, category VARCHAR(32), name VARCHAR(128),
 price DECIMAL(10,2), image_url VARCHAR(128), highlights VARCHAR(255),
 scenario_tags VARCHAR(255), after_sale_limit VARCHAR(255)
) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
INSERT INTO qc_catalog VALUES
('SKU-PHN-618','手机平板','星河 X1 5G 智能手机',2499,'/products/qc-x1.webp','12GB+256GB，120Hz，双卡双待','校园,通讯,拍照','激活状态，具体以订单可申请类型和审核结果为准'),
('SKU-TAB-618','手机平板','星河 Pad S 学习平板',1899,'/products/qc-pad-s.webp','11 英寸，分屏笔记，支持 Pencil 2，笔另购','网课,学习,办公','包装与激活，具体以订单可申请类型和审核结果为准'),
('QC-PENCIL-2','手机平板','星河 Pencil 2 智能手写笔',199,'/products/qc-pencil-2.webp','压感、防误触、磁吸收纳，适配 Pad S','课堂,笔记,绘画','配对与笔尖，具体以订单可申请类型和审核结果为准'),
('SKU-AUD-101','影音娱乐','声境 Air Pro 主动降噪耳机',599,'/products/qc-air-pro.webp','最高 40dB 降噪，双设备，入耳式，单次约 7 小时','自习,通勤,降噪','耳塞与充电仓，具体以订单可申请类型和审核结果为准'),
('SKU-AUD-404','影音娱乐','声境 Air Lite 蓝牙耳机',199,'/products/qc-air-lite.webp','半入耳，低延迟，不支持主动降噪和双设备','通勤,运动,蓝牙','蓝牙配对，具体以订单可申请类型和审核结果为准'),
('SKU-AUD-303','影音娱乐','声境 Mini 便携蓝牙音箱',299,'/products/qc-mini.webp','蓝牙连接，立体声，便携设计','宿舍,音乐,蓝牙','连接与音量，具体以订单可申请类型和审核结果为准'),
('SKU-CAM-618','影音娱乐','拾光 Action 4K 运动相机',1099,'/products/qc-action.webp','4K 录像，电子防抖，旅行拍摄','旅行,运动,录像','套装配件，具体以订单可申请类型和审核结果为准'),
('SKU-CUS-501','电脑外设','键域 K98 定制机械键盘',899,'/products/qc-k98.webp','98 键布局，刻字和轴体定制','编程,定制,桌搭','定制商品非质量问题不支持无理由退货，具体以订单可申请类型和审核结果为准'),
('QC-K75','电脑外设','键域 K75 双模机械键盘',269,'/products/qc-k75.webp','紧凑布局，蓝牙和有线连接','宿舍,办公,蓝牙','模式切换，具体以订单可申请类型和审核结果为准'),
('QC-M3','电脑外设','键域 M3 静音无线鼠标',89,'/products/qc-m3.webp','轻量设计，静音按键，USB 接收器','图书馆,自习,静音','接收器完整性，具体以订单可申请类型和审核结果为准'),
('SKU-MON-618','电脑外设','键域 Vision 27 电竞显示器',1299,'/products/qc-vision.webp','27 英寸，2K 曲面，高刷新率','游戏,桌搭,编程','信号源与接口，具体以订单可申请类型和审核结果为准'),
('QC-DOCK-7','电脑外设','键域 Dock 7 多功能扩展坞',169,'/products/qc-dock.webp','HDMI、USB、PD 扩展，视频输出需主机支持','投屏,实验室,扩展','兼容性核对，具体以订单可申请类型和审核结果为准'),
('SKU-PWR-202','充电存储','速能 GaN 65W 快充充电器',199,'/products/qc-gan.webp','多口，PD 快充，便携','快充,差旅,办公','协议与功率分配，具体以订单可申请类型和审核结果为准'),
('QC-POWER-20','充电存储','速能 Power 20000 移动电源',149,'/products/qc-power.webp','20000mAh，双向快充，电量显示','通勤,旅行,充电','充电接口，具体以订单可申请类型和审核结果为准'),
('QC-FLASH-128','充电存储','速能 Flash 128GB 高速U盘',79,'/products/qc-flash.webp','USB 3.2，双接口，金属机身','课程,存储,备份','容量显示与数据备份，具体以订单可申请类型和审核结果为准'),
('SKU-WAT-618','智能穿戴','星河 Watch Pro 智能运动手表',999,'/products/qc-watch.webp','GPS 定位，多种运动模式','跑步,定位,运动','手机配对，具体以订单可申请类型和审核结果为准'),
('QC-BAND-6','智能穿戴','星河 Band 6 智能运动手环',199,'/products/qc-band.webp','轻量佩戴，运动记录，消息提醒','运动,校园,通知','通知授权，具体以订单可申请类型和审核结果为准'),
('SKU-DRY-618','校园生活','青橙生活高速负离子吹风机',799,'/products/qc-dryer.webp','高速风干，恒温控制','宿舍,个护,吹发','使用环境与供电，具体以订单可申请类型和审核结果为准'),
('QC-LED','校园生活','青橙生活 LED 阅读台灯',129,'/products/qc-lamp.webp','多档调光、色温调节、折叠灯臂','自习,阅读,照明','灯臂与调光，具体以订单可申请类型和审核结果为准'),
('QC-FAN','校园生活','青橙生活 USB 桌面小风扇',59,'/products/qc-fan.webp','三档风速，USB 供电，桌面使用','桌面,宿舍,夏季','供电与档位，具体以订单可申请类型和审核结果为准');

INSERT INTO product_category(name)
SELECT DISTINCT q.category FROM qc_catalog q LEFT JOIN product_category c ON c.name=q.category WHERE c.id IS NULL;

-- 仅下架明确识别的旧商品，不更改库存、订单或凭证。
UPDATE product SET active=0, version=version+1,updated_at=UTC_TIMESTAMP(6)
WHERE active=1 AND deleted_at IS NULL AND (code IN ('SKU-VAC-618','SKU-AIR-618','SKU-COF-618','SKU-AIRP-618','SKU-PPS-618','SKU-LOCK-618','FRONT-QA-08176394700','FRONT-QA-27447698700')
 OR (code='3123' AND name='4124') OR (code='test' AND name='test1'));

UPDATE product p JOIN qc_catalog q ON q.code=p.code JOIN product_category c ON c.name=q.category
SET p.name=q.name,p.category=q.category,p.category_id=c.id,p.image_url=q.image_url,
 p.highlights=q.highlights,p.scenario_tags=q.scenario_tags,
 p.description=CONCAT('适用场景：',REPLACE(q.scenario_tags,',','、'),'。',q.highlights,'。'),
 p.version=p.version+1,p.updated_at=UTC_TIMESTAMP(6)
WHERE p.active=1 AND p.deleted_at IS NULL;

INSERT INTO product(code,name,category,category_id,active,price,stock,image_url,description,highlights,scenario_tags,returnable,after_sale_limit,created_at,updated_at)
SELECT q.code,q.name,q.category,c.id,1,q.price,50,q.image_url,
 CONCAT('适用场景：',REPLACE(q.scenario_tags,',','、'),'。',q.highlights,'。'),q.highlights,q.scenario_tags,1,q.after_sale_limit,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)
FROM qc_catalog q JOIN product_category c ON c.name=q.category LEFT JOIN product p ON p.code=q.code
WHERE p.id IS NULL AND q.code LIKE 'QC-%';

-- 历史商品保留原分类文字；只移除废弃分类的外键关联。
UPDATE product p JOIN product_category c ON p.category_id=c.id SET p.category_id=NULL,p.version=p.version+1
WHERE (p.active=0 OR p.deleted_at IS NOT NULL) AND c.name IN ('家用电器','手机数码','智能家居','消费电子','电脑办公','美妆个护','运动户外','改名验收分类8308062900续','删除并发验收3437421400');
DELETE c FROM product_category c LEFT JOIN product p ON p.category_id=c.id WHERE p.id IS NULL
 AND c.name IN ('家用电器','手机数码','智能家居','消费电子','电脑办公','美妆个护','运动户外','改名验收分类8308062900续','删除并发验收3437421400');
UPDATE product_promotion SET active=0 WHERE active=1 AND promotion_name IN ('消费电子活动会场','数码国补会场','智能家居换新会场','生活个护小家电会场','运动户外满减会场');
-- 批处理遇到错误必须中止，不使用 --force。守卫失败时断开连接回滚。
CREATE TEMPORARY TABLE qc_guard (ok INT NOT NULL PRIMARY KEY);
INSERT INTO qc_guard VALUES(0);
INSERT INTO qc_guard SELECT (COUNT(*)=20 AND COUNT(DISTINCT p.category_id)=6 AND SUM(p.price=q.price)=20)
 FROM product p JOIN qc_catalog q ON q.code=p.code WHERE p.active=1 AND p.deleted_at IS NULL;
INSERT INTO qc_guard SELECT IF(COUNT(*)=6,2,0) FROM product_category;
INSERT INTO qc_guard SELECT IF(COUNT(*)=20,3,0) FROM product WHERE active=1 AND deleted_at IS NULL;
DROP TEMPORARY TABLE qc_guard,qc_catalog;
COMMIT;

