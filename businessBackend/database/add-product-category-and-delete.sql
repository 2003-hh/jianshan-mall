-- Select the target database first. Run with application writers stopped.
CREATE TABLE IF NOT EXISTS product_category (
  id BIGINT NOT NULL AUTO_INCREMENT,
  name VARCHAR(255) NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_product_category_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'category_id'),
  'DO 0', 'ALTER TABLE product ADD COLUMN category_id BIGINT DEFAULT NULL');
PREPARE product_upgrade FROM @ddl;
EXECUTE product_upgrade;
DEALLOCATE PREPARE product_upgrade;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'product' AND column_name = 'deleted_at'),
  'DO 0', 'ALTER TABLE product ADD COLUMN deleted_at DATETIME(6) DEFAULT NULL');
PREPARE product_upgrade FROM @ddl;
EXECUTE product_upgrade;
DEALLOCATE PREPARE product_upgrade;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.referential_constraints
  WHERE constraint_schema = DATABASE() AND table_name = 'product' AND constraint_name = 'fk_product_category'),
  'DO 0', 'ALTER TABLE product ADD CONSTRAINT fk_product_category FOREIGN KEY (category_id) REFERENCES product_category(id) ON DELETE RESTRICT');
PREPARE product_upgrade FROM @ddl;
EXECUTE product_upgrade;
DEALLOCATE PREPARE product_upgrade;

START TRANSACTION;
INSERT INTO product_category (name)
SELECT DISTINCT TRIM(p.category) FROM product p
WHERE p.category_id IS NULL AND TRIM(p.category) <> ''
  AND NOT EXISTS (SELECT 1 FROM product_category c WHERE c.name = TRIM(p.category));

UPDATE product p
JOIN product_category c ON c.name = TRIM(p.category)
SET p.category_id = c.id, p.category = c.name
WHERE p.category_id IS NULL;
COMMIT;
