CREATE TABLE users(id uuid PRIMARY KEY, email text UNIQUE NOT NULL, password_hash text NOT NULL);
CREATE TABLE sessions(token_hash text PRIMARY KEY, user_id uuid NOT NULL REFERENCES users, expires_at timestamptz NOT NULL);
CREATE TABLE products(id text PRIMARY KEY, name text NOT NULL, description text NOT NULL, price_minor bigint NOT NULL CHECK (price_minor > 0), icon text NOT NULL);
CREATE TABLE cart_items(user_id uuid NOT NULL REFERENCES users, product_id text NOT NULL REFERENCES products,
  quantity int NOT NULL CHECK (quantity BETWEEN 1 AND 10), PRIMARY KEY (user_id, product_id));
CREATE TABLE orders(id text PRIMARY KEY, user_id uuid NOT NULL REFERENCES users, total_minor bigint NOT NULL, currency text NOT NULL,
  status text NOT NULL, payment_id text, session_id text, attempt int NOT NULL DEFAULT 1, refunded_minor bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now());
CREATE INDEX orders_user ON orders(user_id, created_at DESC);
CREATE TABLE order_items(order_id text NOT NULL REFERENCES orders, product_id text NOT NULL REFERENCES products,
  name text NOT NULL, price_minor bigint NOT NULL, quantity int NOT NULL, PRIMARY KEY (order_id, product_id));
CREATE TABLE webhook_inbox(event_id text PRIMARY KEY, type text NOT NULL, received_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE refund_requests(order_id text PRIMARY KEY REFERENCES orders, refund_id text, status text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now());

INSERT INTO products VALUES
 ('p_headphones','Aurora Wireless Headphones','Over-ear, 30 hour battery.',249900,'🎧'),
 ('p_keyboard','Keystone Mechanical Keyboard','75% layout, hot-swappable.',399900,'⌨️'),
 ('p_mouse','Glide Wireless Mouse','Lightweight, USB-C charging.',129900,'🖱️'),
 ('p_watch','Pulse Smart Watch','AMOLED display, 7 day battery.',549900,'⌚'),
 ('p_speaker','Echo Mini Speaker','Pocket size, water resistant.',179900,'🔊'),
 ('p_webcam','Clarity 1080p Webcam','Dual microphone, privacy shutter.',219900,'📷');
