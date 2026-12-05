-- =========================================================
-- webhook_platform: schema
-- =========================================================
DROP DATABASE IF EXISTS webhook_platform;
CREATE DATABASE webhook_platform CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE webhook_platform;

CREATE TABLE customers (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  name        VARCHAR(100) NOT NULL,
  email       VARCHAR(254) NOT NULL,
  created_at  DATETIME(3)  NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (id),
  CONSTRAINT uq_customer_email UNIQUE (email)
);

CREATE TABLE endpoints (
  id            BIGINT        NOT NULL AUTO_INCREMENT,
  customer_id   BIGINT        NOT NULL,
  url           VARCHAR(2048) NOT NULL,
  secret        VARCHAR(64)   NOT NULL,
  max_attempts  INT           NOT NULL DEFAULT 5,
  active        BOOLEAN       NOT NULL DEFAULT TRUE,
  created_at    DATETIME(3)   NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (id),
  CONSTRAINT chk_max_attempts CHECK (max_attempts BETWEEN 1 AND 20),
  CONSTRAINT fk_endpoint_customer FOREIGN KEY (customer_id) REFERENCES customers(id)
);

CREATE TABLE event_types (
  id    BIGINT       NOT NULL AUTO_INCREMENT,
  name  VARCHAR(100) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_event_type_name UNIQUE (name)
);

CREATE TABLE subscriptions (
  endpoint_id    BIGINT NOT NULL,
  event_type_id  BIGINT NOT NULL,
  PRIMARY KEY (endpoint_id, event_type_id),
  CONSTRAINT fk_subs_endpoint   FOREIGN KEY (endpoint_id)   REFERENCES endpoints(id)   ON DELETE CASCADE,
  CONSTRAINT fk_subs_event_type FOREIGN KEY (event_type_id) REFERENCES event_types(id) ON DELETE RESTRICT
);

CREATE TABLE endpoint_tags (
  endpoint_id  BIGINT      NOT NULL,
  tag          VARCHAR(20) NOT NULL,
  PRIMARY KEY (endpoint_id, tag),
  CONSTRAINT fk_tag_endpoint FOREIGN KEY (endpoint_id) REFERENCES endpoints(id) ON DELETE CASCADE
);

CREATE TABLE events (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  event_id    VARCHAR(64)  COLLATE utf8mb4_bin NOT NULL,
  event_type  VARCHAR(100) NOT NULL,
  payload     JSON         NOT NULL,
  created_at  DATETIME(3)  NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (id),
  CONSTRAINT uq_event_id UNIQUE (event_id),
  CONSTRAINT fk_event_type FOREIGN KEY (event_type) REFERENCES event_types(name)
);

CREATE TABLE deliveries (
  id           BIGINT        NOT NULL AUTO_INCREMENT,
  event_id     BIGINT        NOT NULL,
  endpoint_id  BIGINT        NOT NULL,
  attempt      INT           NOT NULL,
  status       VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
  http_status  SMALLINT      NULL,
  due_at       DATETIME(3)   NOT NULL,
  target_url   VARCHAR(2048) NULL,
  claimed_by   VARCHAR(50)   NULL,
  lease_until  DATETIME(3)   NULL,
  created_at   DATETIME(3)   NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (id),
  CONSTRAINT uq_attempt UNIQUE (event_id, endpoint_id, attempt),
  CONSTRAINT chk_attempt CHECK (attempt >= 1),
  CONSTRAINT chk_status CHECK (status IN ('PENDING','IN_FLIGHT','SUCCESS','RETRY','GIVE_UP')),
  CONSTRAINT chk_http CHECK (http_status BETWEEN 100 AND 599),
  CONSTRAINT fk_del_event    FOREIGN KEY (event_id)    REFERENCES events(id),
  CONSTRAINT fk_del_endpoint FOREIGN KEY (endpoint_id) REFERENCES endpoints(id),
  INDEX idx_status_due (status, due_at)
);

-- =========================================================
-- seed data
-- =========================================================
INSERT INTO customers (id, name, email) VALUES
 (1, 'Acme Shop', 'dev@acme.example'),
 (2, 'Globex CRM', 'ops@globex.example');

INSERT INTO endpoints (id, customer_id, url, secret, max_attempts, active) VALUES
 (1, 1, 'https://shop.example/hooks', 'whsec_shop', 5, TRUE),
 (2, 2, 'https://crm.example/in',     'whsec_crm',  3, TRUE),
 (3, 1, 'https://old.example/hook',   'whsec_old',  5, FALSE);

INSERT INTO event_types (id, name) VALUES
 (1, 'order.created'), (2, 'order.paid'), (3, 'order.refunded');

INSERT INTO subscriptions (endpoint_id, event_type_id) VALUES
 (1, 1), (1, 2), (1, 3), (2, 1);

INSERT INTO endpoint_tags (endpoint_id, tag) VALUES
 (1, 'vip'), (1, 'urgent');

INSERT INTO events (id, event_id, event_type, payload) VALUES
 (1, 'evt_1001', 'order.created',  '{"orderId":1001,"amount":499.00}'),
 (2, 'evt_1002', 'order.paid',     '{"orderId":1001,"amount":499.00}'),
 (3, 'evt_1003', 'order.refunded', '{"orderId":1001,"amount":199.00}');

INSERT INTO deliveries (event_id, endpoint_id, attempt, status, http_status, due_at, target_url) VALUES
 (1, 1, 1, 'SUCCESS', 200,  UTC_TIMESTAMP(3) - INTERVAL 60 MINUTE, 'https://shop.example/hooks'),
 (1, 2, 1, 'RETRY',   503,  UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE, 'https://crm.example/in'),
 (1, 2, 2, 'PENDING', NULL, UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE,  NULL),
 (2, 1, 1, 'PENDING', NULL, UTC_TIMESTAMP(3) - INTERVAL 2 MINUTE,  NULL),
 (3, 1, 1, 'PENDING', NULL, UTC_TIMESTAMP(3) + INTERVAL 5 MINUTE,  NULL);