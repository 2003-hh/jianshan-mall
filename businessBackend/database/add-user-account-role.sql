-- Run once on an existing Ecommerce schema that has user_account but no role table or role_id.
CREATE TABLE `role` (
  `role_id` smallint unsigned NOT NULL,
  `role_code` varchar(32) NOT NULL,
  PRIMARY KEY (`role_id`),
  UNIQUE KEY `uk_role_code` (`role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `role` (`role_id`, `role_code`) VALUES (0, 'CUSTOMER'), (1, 'ADMIN');

ALTER TABLE `user_account`
  ADD COLUMN `role_id` smallint unsigned NOT NULL DEFAULT 0,
  ADD CONSTRAINT `fk_user_account_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`role_id`);
