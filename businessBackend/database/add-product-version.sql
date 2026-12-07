-- Apply once to existing databases before starting product-service.
ALTER TABLE `product` ADD COLUMN `version` bigint NOT NULL DEFAULT 0;
