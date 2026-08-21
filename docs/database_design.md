# Database Design
## PostgreSQL Database Performance & Monitoring System

---

## Schema Overview

Six normalized tables forming an e-commerce domain:

```
categories (62 rows)
     │
     └── products (10,000+)
              │
              └── order_items (1,000,000+) ──┐
                                             │
customers (50,000+) ── orders (500,000+) ────┘
                             │
                          payments (500,000+)
```

---

## Table Descriptions

### `categories`
| Column | Type | Constraints | Notes |
|--------|------|------------|-------|
| category_id | SERIAL | PK | Auto-increment |
| category_name | VARCHAR(100) | NOT NULL, UNIQUE | Unique across all categories |
| description | TEXT | — | Optional |
| created_at | TIMESTAMPTZ | NOT NULL DEFAULT NOW() | Auto-set |

**Design rationale:** Separating categories from products eliminates the update anomaly. Renaming a category updates exactly one row.

---

### `customers`
| Column | Type | Constraints | Notes |
|--------|------|------------|-------|
| customer_id | SERIAL | PK | Surrogate key |
| first_name | VARCHAR(100) | NOT NULL | — |
| last_name | VARCHAR(100) | NOT NULL | — |
| email | VARCHAR(255) | NOT NULL, UNIQUE | Business natural key |
| phone | VARCHAR(30) | — | Optional |
| date_of_birth | DATE | — | Optional |
| status | VARCHAR(20) | CHECK (status IN (...)) | active/inactive/suspended/deleted |
| created_at | TIMESTAMPTZ | NOT NULL DEFAULT NOW() | — |
| updated_at | TIMESTAMPTZ | NOT NULL DEFAULT NOW() | Auto-updated by trigger |

**Status design:** Soft deletes use `status='deleted'` to preserve FK references in historical orders. Hard deletes would violate `ON DELETE RESTRICT` on orders.

---

### `products`
| Column | Type | Constraints | Notes |
|--------|------|------------|-------|
| product_id | SERIAL | PK | — |
| category_id | INT | FK (categories), NOT NULL | ON DELETE RESTRICT — can't delete category with products |
| product_name | VARCHAR(255) | NOT NULL | — |
| sku | VARCHAR(100) | NOT NULL, UNIQUE | Business identifier |
| price | NUMERIC(12,2) | CHECK (price >= 0) | Never FLOAT for money |
| stock_quantity | INT | CHECK (stock_quantity >= 0) | Updated by order transactions |
| status | VARCHAR(20) | CHECK (status IN (...)) | active/inactive/discontinued |

**`NUMERIC` vs `FLOAT` for money:** `FLOAT` uses IEEE 754 binary representation which cannot exactly represent 0.1 in binary. `NUMERIC(12,2)` stores exact decimal values — essential for financial data.

---

### `orders`
| Column | Type | Constraints | Notes |
|--------|------|------------|-------|
| order_id | SERIAL | PK | — |
| customer_id | INT | FK (customers) NOT NULL | ON DELETE RESTRICT |
| order_date | TIMESTAMPTZ | NOT NULL DEFAULT NOW() | — |
| order_status | VARCHAR(30) | CHECK (status IN (...)) | 7 valid states |
| total_amount | NUMERIC(14,2) | CHECK (>= 0) | Denormalized sum of line items |
| shipping_address | TEXT | — | Snapshot at order time |

**`total_amount` denormalization:** Stored for fast reporting queries. Validated by `ValidateData.java` to ensure consistency with `SUM(order_items.subtotal)`.

---

### `order_items`
| Column | Type | Constraints | Notes |
|--------|------|------------|-------|
| order_item_id | SERIAL | PK | — |
| order_id | INT | FK (orders) ON DELETE CASCADE | Cascade is correct — items without orders are meaningless |
| product_id | INT | FK (products) ON DELETE RESTRICT | Can't delete product in historical orders |
| quantity | INT | CHECK (> 0) | Must be positive |
| unit_price | NUMERIC(12,2) | CHECK (>= 0) | **Historical snapshot** — not joined from products.price |
| subtotal | NUMERIC(14,2) | CHECK (>= 0) | quantity × unit_price |
| (order_id, product_id) | — | UNIQUE | One line item per product per order |

---

### `payments`
| Column | Type | Constraints | Notes |
|--------|------|------------|-------|
| payment_id | SERIAL | PK | — |
| order_id | INT | FK (orders) ON DELETE RESTRICT | — |
| payment_date | TIMESTAMPTZ | NOT NULL DEFAULT NOW() | — |
| payment_method | VARCHAR(50) | CHECK (method IN (...)) | 6 allowed methods |
| payment_status | VARCHAR(30) | CHECK (status IN (...)) | 5 allowed statuses |
| amount | NUMERIC(14,2) | CHECK (> 0) | Must be positive |
| transaction_reference | VARCHAR(255) | UNIQUE | External gateway reference |

---

## Foreign Key Policies Summary

| FK | ON DELETE | ON UPDATE | Rationale |
|----|-----------|-----------|-----------|
| products → categories | RESTRICT | CASCADE | Can't orphan products; category_id changes propagate |
| orders → customers | RESTRICT | CASCADE | Can't orphan orders; customer_id changes propagate |
| order_items → orders | CASCADE | — | Items are owned by the order |
| order_items → products | RESTRICT | — | Historical orders preserve product references |
| payments → orders | RESTRICT | — | Payments must have a valid order |
