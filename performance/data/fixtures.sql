USE Ecommerce_Perf;
INSERT INTO product_category(id,name) VALUES(901,'PERF');
INSERT INTO product(id,code,name,category,category_id,price,stock,active,returnable,created_at,updated_at)
WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<20)
SELECT 900000+i,CONCAT('PERF-',i),CONCAT('Perf product ',i),'PERF',901,99.00,900,1,1,UTC_TIMESTAMP(),UTC_TIMESTAMP() FROM n;
INSERT INTO seckill_activity(id,name,start_time,end_time,payment_timeout_minutes,status,allocation_no,created_by,created_at,updated_at)
VALUES(900001,'CACHE-PERF-ONLY','2025-01-01','2035-01-01',30,'ONGOING','perf-allocation-1','perf',UTC_TIMESTAMP(),UTC_TIMESTAMP());
INSERT INTO seckill_activity_item(activity_id,product_id,product_name,seckill_price,total_stock,available_stock)
SELECT 900001,id,name,49.00,100,100 FROM product WHERE category_id=901;
INSERT INTO seckill_stock_transfer(business_no,activity_id,direction,snapshot,status,created_at,updated_at)
VALUES ('perf-allocation-1',900001,'ALLOCATE',JSON_ARRAY(),'SUCCESS',UTC_TIMESTAMP(),UTC_TIMESTAMP());
