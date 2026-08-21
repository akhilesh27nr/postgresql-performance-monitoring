# Normalization Documentation
## PostgreSQL Database Performance & Monitoring System

---

## What is Database Normalization?

Database normalization is a systematic process of organizing a relational
database to reduce data redundancy and improve data integrity. It works by
decomposing tables into smaller, well-structured tables and defining
relationships between them.

The goal is to eliminate:
- **Repeating groups** (storing multiple similar values in one row)
- **Partial dependencies** (non-key columns depending on part of the key)
- **Transitive dependencies** (non-key columns depending on other non-key columns)
- **Insert anomalies** (inability to record data without unrelated data)
- **Update anomalies** (having to update the same fact in multiple places)
- **Delete anomalies** (losing information unintentionally when deleting a row)

---

## Anti-Pattern: The Un-Normalized Order Table

Before normalization, a naive design might look like this:

```sql
CREATE TABLE bad_orders (
    order_id          INT,
    customer_name     VARCHAR(100),   -- Repeated for every order
    customer_email    VARCHAR(255),   -- Repeated for every order
    customer_phone    VARCHAR(30),    -- Repeated for every order
    product1_name     VARCHAR(255),   -- Violates 1NF: repeating groups
    product1_price    NUMERIC,
    product1_qty      INT,
    product2_name     VARCHAR(255),
    product2_price    NUMERIC,
    product2_qty      INT,
    product3_name     VARCHAR(255),
    product3_price    NUMERIC,
    product3_qty      INT,
    -- Maximum 3 products per order — arbitrary limit!
    order_date        DATE,
    payment_method    VARCHAR(50)
);
```

### Problems with this design:

| Problem | Example |
|---------|---------|
| **1NF violation** | `product1_name`, `product2_name`, `product3_name` are repeating groups |
| **Hard cap** | An order cannot have more than 3 products |
| **Wasted space** | If an order has 1 product, product2 and product3 columns are NULL |
| **Update anomaly** | Changing a customer's email requires updating EVERY order row |
| **Insert anomaly** | Cannot create a customer record until they place an order |
| **Delete anomaly** | Deleting an order deletes all record of the customer |
| **Query impossibility** | "Find all orders containing product X" requires checking 3 columns |

---

## First Normal Form (1NF)

**Rule:** Every column must contain atomic (indivisible) values, and there must be no repeating groups.

### Violation:
```sql
-- Products stored as repeating columns → violates 1NF
product1_name, product2_name, product3_name
```

### Fix — Separate the `order_items` table:
```sql
CREATE TABLE orders (
    order_id    SERIAL PRIMARY KEY,
    customer_id INT,
    order_date  TIMESTAMPTZ
    -- No product columns here!
);

CREATE TABLE order_items (
    order_item_id SERIAL PRIMARY KEY,
    order_id      INT,        -- FK to orders
    product_id    INT,        -- FK to products
    quantity      INT,
    unit_price    NUMERIC
    -- One row per product per order — atomic, no repeating groups
);
```

**Result:** An order can have any number of products. Each row represents exactly one product line item.

---

## Second Normal Form (2NF)

**Rule:** Must be in 1NF, and every non-key column must depend on the **entire** primary key (no partial dependencies).

2NF only applies when there is a composite primary key.

### Example — Partial dependency problem:
If `order_items` used a composite key of `(order_id, product_id)` and stored `product_name` and `category_name`:

```sql
-- Hypothetical bad design
order_items (
    order_id,
    product_id,
    product_name,   -- Depends only on product_id, not on order_id → partial dependency!
    category_name,  -- Also depends only on product_id → partial dependency!
    quantity,       -- Depends on both order_id AND product_id → OK
    unit_price      -- Captured at order time → OK (special case: intentional)
)
```

`product_name` depends only on `product_id`, not on the full `(order_id, product_id)` key.
This is a partial dependency — 2NF violation.

### Fix — Move product attributes to the `products` table:
```sql
CREATE TABLE products (
    product_id    SERIAL PRIMARY KEY,
    category_id   INT,
    product_name  VARCHAR(255),   -- Lives here, not in order_items
    sku           VARCHAR(100),
    price         NUMERIC
);

CREATE TABLE order_items (
    order_item_id SERIAL PRIMARY KEY,
    order_id      INT,
    product_id    INT,            -- FK reference — no product data stored here
    quantity      INT,
    unit_price    NUMERIC         -- Intentional: price at time of order (historical)
);
```

**Result:** Product attributes live in `products`. `order_items` only stores what happened (quantity, price at time of sale).

---

## Third Normal Form (3NF)

**Rule:** Must be in 2NF, and every non-key column must depend **directly** on the primary key (no transitive dependencies).

### Example — Transitive dependency:
If `products` stored `category_name` directly:

```sql
-- Hypothetical bad design
products (
    product_id,
    category_id,
    category_name,   -- Depends on category_id, not on product_id → transitive dependency!
    product_name,
    price
)
```

`category_name` depends on `category_id` which depends on `product_id`. This is a transitive dependency — 3NF violation.

**Update anomaly:** Renaming "Electronics" requires updating thousands of product rows.

### Fix — Separate `categories` table:
```sql
CREATE TABLE categories (
    category_id   SERIAL PRIMARY KEY,
    category_name VARCHAR(100) UNIQUE,  -- Lives here, referenced everywhere
    description   TEXT
);

CREATE TABLE products (
    product_id    SERIAL PRIMARY KEY,
    category_id   INT REFERENCES categories(category_id),  -- FK only
    product_name  VARCHAR(255),
    -- No category_name column here!
    price         NUMERIC
);
```

**Result:** Renaming "Electronics" to "Consumer Electronics" requires updating exactly **one row** in `categories`. All products automatically reflect the new name through the FK reference.

---

## Final Normalized Schema

```
categories ←────── products
                        ↑
customers ←── orders ←── order_items
                  ↓
               payments
```

| Table | Primary Key | Notable Design Decisions |
|-------|------------|--------------------------|
| `categories` | `category_id` | Category name is unique — no duplicates |
| `customers` | `customer_id` | Email is unique — natural business key |
| `products` | `product_id` | SKU is unique — references category_id FK |
| `orders` | `order_id` | References customer_id FK |
| `order_items` | `order_item_id` | References order_id AND product_id FK; stores unit_price at order time |
| `payments` | `payment_id` | References order_id FK; transaction_reference is unique |

### Why `unit_price` in `order_items` is intentional denormalization:

`unit_price` in `order_items` might appear to violate 3NF because `price` is also in `products`.
However, this is a deliberate design decision:

- Product prices change over time (sales, price adjustments)
- An order represents a historical transaction at a specific point in time
- We need to record **what price the customer actually paid**, not the current price
- This is called **snapshot denormalization** — acceptable when the data captures a historical fact

---

## Normalization vs. Performance

Full normalization maximizes data integrity but sometimes requires more JOINs.
For reporting, **read-optimized** designs may introduce controlled denormalization:

| Field | Decision |
|-------|----------|
| `orders.total_amount` | Denormalized sum of `order_items.subtotal` — stored for fast reporting |
| `order_items.subtotal` | Derived from `quantity × unit_price` — stored for performance |

These denormalizations are **validated** by `ValidateData.java` to ensure consistency.
