# SQL interview guide: beginner to lead

This guide uses **PostgreSQL** syntax. Concepts transfer to other relational databases, but syntax, null ordering, isolation guarantees, optimizer behavior, and execution plans vary. For example, SQL Server uses `TOP` or `OFFSET ... FETCH`, while PostgreSQL uses `LIMIT`.

The examples are designed to be run in order in an empty PostgreSQL database. The result tables assume only the sample data below. Unless a query has an `ORDER BY`, its output order is not guaranteed. Currency amounts are illustrative.

## 1. Sample data

```sql
CREATE TABLE departments (
    department_id INT PRIMARY KEY,
    department_name VARCHAR(50) NOT NULL UNIQUE
);

CREATE TABLE employees (
    employee_id INT PRIMARY KEY,
    employee_name VARCHAR(50) NOT NULL,
    department_id INT REFERENCES departments(department_id),
    manager_id INT REFERENCES employees(employee_id),
    salary NUMERIC(10, 2),
    hired_on DATE NOT NULL
);

CREATE TABLE orders (
    order_id INT PRIMARY KEY,
    employee_id INT NOT NULL REFERENCES employees(employee_id),
    amount NUMERIC(10, 2) NOT NULL,
    status VARCHAR(20) NOT NULL,
    ordered_on DATE NOT NULL
);

INSERT INTO departments VALUES
    (10, 'Engineering'), (20, 'Sales'), (30, 'HR'), (40, 'Support');

-- Managers are inserted before their direct reports.
INSERT INTO employees VALUES
    (1, 'Alice', 10, NULL, 100000, DATE '2020-01-15'),
    (2, 'Bob',   10, 1,     80000, DATE '2021-03-01'),
    (3, 'Cara',  10, 1,     80000, DATE '2022-05-10'),
    (4, 'Dan',   20, NULL,  90000, DATE '2019-07-01'),
    (5, 'Eve',   20, 4,     60000, DATE '2023-02-01'),
    (6, 'Frank', 30, NULL,   NULL, DATE '2024-01-01'),
    (7, 'Grace', NULL, NULL, 70000, DATE '2024-06-01');

INSERT INTO orders VALUES
    (101, 2, 200, 'paid',    DATE '2024-01-10'),
    (102, 2, 150, 'pending', DATE '2024-01-11'),
    (103, 4, 300, 'paid',    DATE '2024-02-01'),
    (104, 5, 100, 'paid',    DATE '2024-02-02'),
    (105, 5,  50, 'paid',    DATE '2024-02-03');
```

Engineering has three employees, Sales has two, HR has one, Support has none, and Grace has no department. Bob has two orders and Eve has two; that one-to-many relationship matters in joins.

## 2. How a query works

**Question: In what order is a query processed?**

The following is a useful *logical* model, not a promise about physical execution:

1. `FROM` builds the input, including joins and their `ON` conditions.
2. `WHERE` filters individual input rows; only predicates that are `TRUE` survive.
3. `GROUP BY` forms groups and aggregates are calculated.
4. `HAVING` filters groups.
5. `SELECT` evaluates the output expressions, including window functions over the remaining rows.
6. `DISTINCT` removes duplicate selected rows.
7. `ORDER BY` sorts the result.
8. `LIMIT`/`OFFSET` restricts the result.

The optimizer may reorder or combine physical operations when it can preserve semantics. For example, it may push a filter closer to a table scan. Window functions logically run after grouping and `HAVING`; use a subquery to filter on their results.

```sql
SELECT d.department_name, COUNT(*) AS employee_count
FROM departments AS d
JOIN employees AS e ON e.department_id = d.department_id
WHERE e.salary >= 80000
GROUP BY d.department_id, d.department_name
HAVING COUNT(*) >= 2
ORDER BY employee_count DESC, d.department_name;
```

Step by step:

1. The inner join matches each employee with a department; Grace and empty Support do not match.
2. `WHERE` retains Alice, Bob, Cara, and Dan; Frank's `NULL` salary does not pass.
3. The groups are Engineering (3 rows) and Sales (1 row).
4. `HAVING` removes Sales. The selected count is 3.
5. Sorting yields the single row: `Engineering | 3`.

**Question: What happens when SQL executes?** A typical pipeline is parsing and syntax checking; name and type resolution; rewriting; cost-based optimization using statistics; and execution of a chosen physical plan. A plan may use scans, joins, sorts, hashes, or aggregates. The exact operators and their order depend on the database, data, indexes, statistics, and query.

## 3. Beginner: selecting and filtering

### SELECT, WHERE, ORDER BY and LIMIT

```sql
SELECT employee_name, salary
FROM employees
WHERE salary >= 80000
ORDER BY salary DESC, employee_id ASC
LIMIT 3;
```

The filter keeps Alice, Bob, Cara, and Dan. The sort orders them Alice (100000), Dan (90000), Bob (80000), Cara (80000); the unique `employee_id` tie-breaker makes the first three deterministic. `LIMIT` keeps Alice, Dan, and Bob.

**Question: What is the difference between `WHERE` and `HAVING`?** `WHERE` filters rows before grouping; `HAVING` filters groups after aggregation. Use `WHERE` for row conditions and `HAVING` for aggregate conditions. An aggregate such as `COUNT(*)` cannot be used directly in `WHERE`.

**Question: What is `DISTINCT`?** It removes duplicate *selected tuples*, not duplicates from a particular column independently.

```sql
SELECT DISTINCT department_id
FROM employees
ORDER BY department_id NULLS LAST;
-- 10, 20, 30, NULL
```

### NULL and three-valued logic

**Question: Is `NULL = NULL` true?** No. `NULL` represents an unknown or missing value; comparisons such as `=`, `<>`, `<`, and `>` involving it generally yield `UNKNOWN`. `WHERE` retains only `TRUE`, so use `IS NULL` or `IS NOT NULL`.

```sql
SELECT employee_name
FROM employees
WHERE salary IS NULL;
-- Frank

SELECT employee_name, COALESCE(salary, 0) AS displayed_salary
FROM employees;
```

`COALESCE` returns the first non-null argument. Replacing missing salary with zero is a presentation/business decision, not proof the salary is zero. PostgreSQL also supports null-safe comparison with `IS NOT DISTINCT FROM`.

**Question: How do `AND`, `OR`, and `NOT` handle unknown?** `FALSE AND UNKNOWN` is false; `TRUE AND UNKNOWN` is unknown. `TRUE OR UNKNOWN` is true; `FALSE OR UNKNOWN` is unknown. `NOT UNKNOWN` remains unknown.

### IN, BETWEEN, LIKE and CASE

```sql
SELECT employee_name
FROM employees
WHERE department_id IN (10, 20)
  AND salary BETWEEN 80000 AND 100000
ORDER BY employee_id;
-- Alice, Bob, Cara, Dan; BETWEEN includes both endpoints

SELECT employee_name FROM employees WHERE employee_name LIKE 'A%';
-- Alice; % matches zero or more characters, _ matches one

SELECT employee_name,
       CASE
           WHEN salary IS NULL THEN 'unknown'
           WHEN salary >= 90000 THEN 'high'
           ELSE 'standard'
       END AS salary_band
FROM employees;
```

**Question: How does `IN` work?** Conceptually it tests equality against values or rows produced by a subquery; the optimizer may implement it differently. `NULL` can make the result unknown when no match is found. The `NOT IN` pitfall is covered below.

### Common scalar functions

Scalar functions produce a value for each input row, unlike aggregates, which combine rows. Names and behavior are engine-specific.

```sql
SELECT employee_name,
       UPPER(employee_name) AS uppercase_name,
       LENGTH(employee_name) AS name_length,
       EXTRACT(YEAR FROM hired_on) AS hire_year,
       ROUND(salary / NULLIF(12, 0), 2) AS monthly_salary
FROM employees
WHERE employee_id = 1;
-- Alice | ALICE | 5 | 2020 | 8333.33
```

`NULLIF(a, b)` returns null when the arguments are equal, and otherwise returns `a`. It is useful for preventing division by zero when a denominator comes from data; the resulting null must still be handled according to the business rule. Use `CAST(value AS type)` for explicit conversions; invalid conversions can fail.

## 4. Joins, step by step

**Question: What is a join?** A join combines rows from two inputs according to a condition. A matching row pair becomes an output row; one-to-many relationships can repeat values from the one side.

### INNER JOIN

```sql
SELECT e.employee_name, d.department_name
FROM employees AS e
INNER JOIN departments AS d ON d.department_id = e.department_id
ORDER BY e.employee_id;
```

For each logical pair, the `ON` condition must be true. Six employees match: Alice, Bob, Cara, Dan, Eve, and Frank. Grace has no matching department; Support has no matching employee. Neither appears.

### LEFT and RIGHT OUTER JOIN

```sql
SELECT d.department_name, e.employee_name
FROM departments AS d
LEFT JOIN employees AS e ON e.department_id = d.department_id
ORDER BY d.department_id, e.employee_id;
```

First, matching pairs are produced. Then each unmatched **left** department gets one null-extended row. Support therefore appears as `Support | NULL`. Grace is not included because the preserved side is departments.

`RIGHT JOIN` preserves the right input instead. The following preserves the same departments and is equivalent in result to the preceding query:

```sql
SELECT d.department_name, e.employee_name
FROM employees AS e
RIGHT JOIN departments AS d ON e.department_id = d.department_id
ORDER BY d.department_id, e.employee_id;
```

**Question: Why can a `WHERE` condition accidentally turn a left join into an inner join?**

```sql
-- Keeps every department, even if it has no employee earning at least 90000.
SELECT d.department_name, e.employee_name
FROM departments AS d
LEFT JOIN employees AS e
    ON e.department_id = d.department_id AND e.salary >= 90000;

-- Removes null-extended rows after the join.
SELECT d.department_name, e.employee_name
FROM departments AS d
LEFT JOIN employees AS e ON e.department_id = d.department_id
WHERE e.salary >= 90000;
```

In the first query the salary condition participates in matching; HR and Support receive null-extended rows. In the second, the condition is unknown for those rows, so `WHERE` removes them. Engineering and Sales each have a matching employee in both.

### FULL OUTER JOIN

```sql
SELECT d.department_name, e.employee_name
FROM departments AS d
FULL OUTER JOIN employees AS e ON e.department_id = d.department_id
ORDER BY d.department_id NULLS LAST, e.employee_id;
```

It returns matched pairs plus unmatched rows from **both** inputs: Support has a null employee, and Grace has a null department. PostgreSQL supports this directly; some databases require emulation.

### CROSS JOIN and SELF JOIN

```sql
-- Cartesian product: 4 departments x 7 employees = 28 rows.
SELECT d.department_name, e.employee_name
FROM departments AS d
CROSS JOIN employees AS e;

-- A table can play two roles: employee and manager.
SELECT e.employee_name, m.employee_name AS manager
FROM employees AS e
LEFT JOIN employees AS m ON m.employee_id = e.manager_id
ORDER BY e.employee_id;
-- Bob and Cara report to Alice; Eve reports to Dan; others have NULL.
```

**Question: What are non-equi joins?** Joins whose conditions use operators other than equality, such as a date falling within a price period. Ensure intervals do not overlap if exactly one match is expected.

```sql
-- Given price_periods(product_id, valid_from, valid_to, price)
-- and order_items(product_id, ordered_on), with exclusive valid_to:
-- JOIN price_periods p ON p.product_id = i.product_id
--   AND i.ordered_on >= p.valid_from AND i.ordered_on < p.valid_to
```

**Question: Why did a join increase my row count?** Each matching combination is returned. Bob appears twice in `employees JOIN orders`, once per order. Check relationship cardinality and uniqueness before aggregation. `DISTINCT` is not a general repair: it may hide legitimate duplicates.

## 5. Aggregation, GROUP BY and HAVING

```sql
SELECT d.department_name,
       COUNT(*) AS joined_rows,
       COUNT(e.employee_id) AS employee_count,
       COUNT(e.salary) AS known_salary_count,
       SUM(e.salary) AS total_salary,
       AVG(e.salary) AS average_salary
FROM departments AS d
LEFT JOIN employees AS e ON e.department_id = d.department_id
GROUP BY d.department_id, d.department_name
ORDER BY d.department_id;
```

| Department | joined_rows | employee_count | known_salary_count | total_salary | average_salary |
|---|---:|---:|---:|---:|---:|
| Engineering | 3 | 3 | 3 | 260000 | 86666.67 (rounded here) |
| Sales | 2 | 2 | 2 | 150000 | 75000 |
| HR | 1 | 1 | 0 | NULL | NULL |
| Support | 1 | 0 | 0 | NULL | NULL |

Step by step: the left join creates one null-extended row for Support. `COUNT(*)` counts rows, including that row; `COUNT(column)` counts non-null values. `SUM` and `AVG` ignore nulls and return null when there are no non-null inputs. Display averages above are rounded; the query itself does not round.

```sql
SELECT department_id, COUNT(*) AS employees
FROM employees
WHERE department_id IS NOT NULL
GROUP BY department_id
HAVING COUNT(*) >= 2
ORDER BY employees DESC, department_id;
-- 10 | 3, 20 | 2
```

**Question: Why must a selected nonaggregated column be grouped?** A group can contain multiple values for that column, so the query needs a defined result. PostgreSQL permits some columns functionally dependent on a grouped primary key, but grouping explicit columns is more portable.

**Question: How can a join inflate totals?** Joining employees to orders and summing salary counts Bob's and Eve's salary once per order. Aggregate each input at its intended grain first:

```sql
WITH order_totals AS (
    SELECT employee_id, SUM(amount) AS order_total
    FROM orders
    GROUP BY employee_id
)
SELECT e.employee_id, e.employee_name, e.salary,
       COALESCE(o.order_total, 0) AS order_total
FROM employees AS e
LEFT JOIN order_totals AS o ON o.employee_id = e.employee_id
ORDER BY e.employee_id;
```

`order_totals` has at most one row per employee, so the join preserves the employee grain. The zero is appropriate only if no orders should be reported as zero.

## 6. Subqueries, EXISTS and CTEs

### Scalar and correlated subqueries

**Question: What is a subquery?** A query nested in another query. A scalar subquery must return at most one row and one column; zero rows gives null, while multiple rows cause an error.

```sql
SELECT employee_name, salary
FROM employees
WHERE salary > (SELECT AVG(salary) FROM employees)
ORDER BY salary DESC, employee_id;
-- Alice and Dan; the overall average of known salaries is 80000.
```

The inner query computes the average of six known salaries. The outer query compares each employee's salary to 80000; Frank's null comparison is unknown.

```sql
SELECT e.employee_name, e.department_id, e.salary
FROM employees AS e
WHERE e.salary > (
    SELECT AVG(peer.salary)
    FROM employees AS peer
    WHERE peer.department_id = e.department_id
)
ORDER BY e.employee_id;
-- Alice and Dan
```

The inner query refers to the current outer employee's department. Logically it calculates that department's average for each outer row, although the optimizer may transform the query. Grace has no equal department match because `NULL = NULL` is unknown; Frank's salary is null.

### EXISTS, NOT EXISTS, IN and NOT IN

```sql
SELECT e.employee_name
FROM employees AS e
WHERE EXISTS (
    SELECT 1 FROM orders AS o
    WHERE o.employee_id = e.employee_id AND o.status = 'paid'
)
ORDER BY e.employee_id;
-- Bob, Dan, Eve; Eve appears once despite having two paid orders.
```

`EXISTS` tests whether the subquery returns at least one row; its select list is not used to produce values. Conceptually, a matching order makes the predicate true. The optimizer may choose a semi-join or another strategy; it does not have to execute a literal loop.

```sql
SELECT e.employee_name
FROM employees AS e
WHERE NOT EXISTS (
    SELECT 1 FROM orders AS o WHERE o.employee_id = e.employee_id
)
ORDER BY e.employee_id;
-- Alice, Cara, Frank, Grace
```

**Question: `IN` vs `EXISTS`?** Both can express membership, and optimizers often transform them into similar plans. `EXISTS` naturally describes a correlated existence test; `IN` compares a value to a set. Choose for clarity, then inspect plans on representative data. They are not always interchangeable when nulls or negation are involved.

**Question: Why is `NOT IN` dangerous with NULL?**

```sql
SELECT employee_name
FROM employees
WHERE employee_id NOT IN (SELECT manager_id FROM employees);
-- No rows: manager_id includes NULL.
```

For a nonmatching ID, `NOT IN` is logically like combining `<>` comparisons with `AND`; comparison with null is unknown, so the filter does not pass. Use `NOT EXISTS` for a null-safe anti-match:

```sql
SELECT e.employee_name
FROM employees AS e
WHERE NOT EXISTS (
    SELECT 1 FROM employees AS report WHERE report.manager_id = e.employee_id
)
ORDER BY e.employee_id;
-- Bob, Cara, Eve, Frank, Grace
```

This includes an outer null key if there is no equality match; add an explicit `IS NOT NULL` if the business rule should exclude such keys.

### Common table expressions (CTEs)

**Question: What is a CTE?** A named query scoped to one statement. It improves composition and readability; it is not inherently faster than a subquery. PostgreSQL may inline or materialize a CTE depending on the query and options.

```sql
WITH department_pay AS (
    SELECT department_id, AVG(salary) AS average_salary
    FROM employees
    WHERE department_id IS NOT NULL
    GROUP BY department_id
)
SELECT d.department_name, p.average_salary
FROM department_pay AS p
JOIN departments AS d ON d.department_id = p.department_id
ORDER BY d.department_id;
```

**Question: How does a recursive CTE work?** An anchor produces initial rows; the recursive term repeatedly consumes the previous iteration's rows until no new rows remain. Use termination and cycle protection appropriate to the data.

```sql
WITH RECURSIVE hierarchy AS (
    SELECT employee_id, employee_name, manager_id, 0 AS depth,
           ARRAY[employee_id] AS path
    FROM employees
    WHERE employee_id = 1
    UNION ALL
    SELECT e.employee_id, e.employee_name, e.manager_id, h.depth + 1,
           h.path || e.employee_id
    FROM employees AS e
    JOIN hierarchy AS h ON e.manager_id = h.employee_id
    WHERE NOT e.employee_id = ANY(h.path)
)
SELECT employee_name, depth FROM hierarchy ORDER BY depth, employee_name;
-- Alice | 0; Bob | 1; Cara | 1
```

The path prevents revisiting an employee on the same path. PostgreSQL arrays and `ANY` here are dialect-specific.

## 7. UNION, UNION ALL and other set operations

```sql
SELECT employee_id FROM orders WHERE status = 'paid'
UNION ALL
SELECT employee_id FROM orders WHERE status = 'pending'
ORDER BY employee_id;
-- 2, 2, 4, 5, 5

SELECT employee_id FROM orders WHERE status = 'paid'
UNION
SELECT employee_id FROM orders WHERE status = 'pending'
ORDER BY employee_id;
-- 2, 4, 5
```

Step by step: each branch produces a compatible single-column result. `UNION ALL` appends the rows and preserves duplicates; `UNION` removes duplicates from the combined result, potentially requiring a hash or sort. The final `ORDER BY` sorts the combined result. `UNION ALL` avoids deduplication and is typically preferable when duplicates are meaningful or already impossible.

**Question: How do `INTERSECT` and `EXCEPT` work?** `INTERSECT` returns distinct rows common to both inputs; `EXCEPT` returns distinct rows from the first input absent from the second. PostgreSQL also supports `INTERSECT ALL` and `EXCEPT ALL` with multiplicity. Corresponding columns must have compatible types, and result column names come from the first query.

```sql
SELECT employee_id FROM orders WHERE status = 'paid'
INTERSECT
SELECT employee_id FROM orders WHERE status = 'pending';
-- 2
```

## 8. Window functions and ranking

**Question: How are window functions different from `GROUP BY`?** `GROUP BY` collapses rows into groups. A window function computes over a defined set of related rows while retaining the input rows. The window's `ORDER BY` controls calculation, not final output order.

```sql
SELECT employee_name, salary,
       ROW_NUMBER() OVER (ORDER BY salary DESC) AS row_num,
       RANK()       OVER (ORDER BY salary DESC) AS rank_num,
       DENSE_RANK() OVER (ORDER BY salary DESC) AS dense_rank_num
FROM employees
WHERE department_id = 10
ORDER BY salary DESC, employee_id;
```

| Employee | Salary | ROW_NUMBER | RANK | DENSE_RANK |
|---|---:|---:|---:|---:|
| Alice | 100000 | 1 | 1 | 1 |
| Bob | 80000 | 2 or 3 | 2 | 2 |
| Cara | 80000 | 3 or 2 | 2 | 2 |

The window sorts salary descending. `ROW_NUMBER` assigns a unique sequence but has no deterministic tie-breaker here. `RANK` gives ties the same rank and leaves gaps; `DENSE_RANK` gives ties the same rank with no gaps. Add a unique tie-breaker **inside the `ROW_NUMBER` window** for reproducible row numbers; do not add it to the other two windows if equal salaries must remain tied. A fourth, lower salary would receive `RANK = 4` and `DENSE_RANK = 3`.

**Question: Find the second-highest distinct salary, including ties.**

```sql
WITH ranked AS (
    SELECT employee_name, salary,
           DENSE_RANK() OVER (ORDER BY salary DESC) AS salary_rank
    FROM employees
    WHERE salary IS NOT NULL
)
SELECT employee_name, salary
FROM ranked
WHERE salary_rank = 2
ORDER BY employee_name;
-- Dan | 90000
```

The inner query ranks distinct salary values; the outer query filters the resulting rank. If fewer than two distinct non-null salaries exist, it returns no rows. Use `PARTITION BY department_id` for separate ranks per department, and define whether null departments form a valid group.

**Question: How do running totals and `LAG` work?**

```sql
SELECT employee_id, order_id, ordered_on, amount,
       SUM(amount) OVER (
           PARTITION BY employee_id ORDER BY ordered_on, order_id
           ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
       ) AS running_total,
       LAG(amount) OVER (
           PARTITION BY employee_id ORDER BY ordered_on, order_id
       ) AS previous_amount
FROM orders
ORDER BY employee_id, ordered_on, order_id;
```

Each employee starts a separate partition. For Bob, order 101 has running total 200 and previous amount null; order 102 has running total 350 and previous amount 200. The explicit `ROWS` frame counts physical rows in the specified order; peer-aware default frames can give different results when ordering values tie.

## 9. Practical interview problems

### Top two employees per department, including ties

```sql
WITH ranked AS (
    SELECT employee_name, department_id, salary,
           DENSE_RANK() OVER (
               PARTITION BY department_id ORDER BY salary DESC
           ) AS salary_rank
    FROM employees
    WHERE department_id IS NOT NULL AND salary IS NOT NULL
)
SELECT department_id, employee_name, salary, salary_rank
FROM ranked
WHERE salary_rank <= 2
ORDER BY department_id, salary_rank, employee_name;
```

Engineering returns Alice, Bob, and Cara because the latter two tie for the second **distinct salary**. Sales returns Dan and Eve. If the requirement is exactly two employees per department, use `ROW_NUMBER` with a deterministic tie-breaker instead; if it is the top two row positions including ties, consider `RANK`.

### Departments without employees

```sql
SELECT d.department_name
FROM departments AS d
WHERE NOT EXISTS (
    SELECT 1 FROM employees AS e WHERE e.department_id = d.department_id
);
-- Support
```

### Find duplicate values

```sql
SELECT department_id, salary, COUNT(*) AS occurrences
FROM employees
WHERE department_id IS NOT NULL AND salary IS NOT NULL
GROUP BY department_id, salary
HAVING COUNT(*) > 1;
-- 10 | 80000 | 2
```

The definition of a duplicate is the chosen key `(department_id, salary)`. Finding duplicates does not imply they should be deleted.

### Conditional aggregation

```sql
SELECT employee_id,
       SUM(CASE WHEN status = 'paid' THEN amount ELSE 0 END) AS paid_amount,
       COUNT(CASE WHEN status = 'pending' THEN 1 END) AS pending_count
FROM orders
GROUP BY employee_id
ORDER BY employee_id;
-- 2 | 200 | 1; 4 | 300 | 0; 5 | 150 | 0
```

The `CASE` expression is evaluated for each order; aggregates then combine values per employee. Employees without orders are absent because the query starts from `orders`.

### Latest order per employee

```sql
WITH ranked_orders AS (
    SELECT o.*,
           ROW_NUMBER() OVER (
               PARTITION BY employee_id
               ORDER BY ordered_on DESC, order_id DESC
           ) AS rn
    FROM orders AS o
)
SELECT employee_id, order_id, ordered_on
FROM ranked_orders
WHERE rn = 1
ORDER BY employee_id;
-- 2 | 102; 4 | 103; 5 | 105
```

The unique order ID resolves same-day ties. This returns one order per employee **with orders**. Use `RANK` without the ID tie-breaker if all orders on the latest date must be returned.

### Complex query: trace data through every stage

**Interview question:** For each department with at least 200 in paid orders during 2024, show the top two **distinct paid-order totals** for employees who individually have at least 100 in paid orders. Include ties. Exclude employees without a department or without a qualifying total.

Run this against the sample data in section 1:

```sql
WITH paid_totals AS (
    SELECT o.employee_id, SUM(o.amount) AS paid_amount
    FROM orders AS o
    WHERE o.status = 'paid'
      AND o.ordered_on >= DATE '2024-01-01'
      AND o.ordered_on < DATE '2025-01-01'
    GROUP BY o.employee_id
),
eligible_departments AS (
    SELECT d.department_id, d.department_name,
           SUM(COALESCE(p.paid_amount, 0)) AS department_paid_amount
    FROM departments AS d
    LEFT JOIN employees AS e ON e.department_id = d.department_id
    LEFT JOIN paid_totals AS p ON p.employee_id = e.employee_id
    GROUP BY d.department_id, d.department_name
    HAVING SUM(COALESCE(p.paid_amount, 0)) >= 200
),
ranked_employees AS (
    SELECT d.department_id, d.department_name, d.department_paid_amount,
           e.employee_id, e.employee_name, p.paid_amount,
           DENSE_RANK() OVER (
               PARTITION BY d.department_id
               ORDER BY p.paid_amount DESC
           ) AS paid_rank
    FROM eligible_departments AS d
    JOIN employees AS e ON e.department_id = d.department_id
    JOIN paid_totals AS p ON p.employee_id = e.employee_id
    WHERE p.paid_amount >= 100
)
SELECT department_name, department_paid_amount,
       employee_name, paid_amount, paid_rank
FROM ranked_employees
WHERE paid_rank <= 2
ORDER BY department_id, paid_rank, employee_id;
```

**Data-flow diagram:** Arrows show logical dependencies, not a guaranteed physical execution sequence. The `paid_totals` result is used in two places.

```mermaid
flowchart TD
    O["orders: 5 rows"] --> F["Filter: paid orders in 2024<br/>4 rows"]
    F --> P["GROUP BY employee_id<br/>paid_totals: 3 rows"]
    D["departments: 4 rows"] --> L["LEFT JOIN employees<br/>then paid_totals: 7 rows"]
    E["employees: 7 rows"] --> L
    P --> L
    L --> G["GROUP BY department<br/>4 groups"]
    G --> H["HAVING department total >= 200<br/>2 departments"]
    H --> J["JOIN employees and paid_totals<br/>3 rows"]
    E --> J
    P --> J
    J --> W["WHERE employee total >= 100<br/>3 rows"]
    W --> R["DENSE_RANK per department<br/>3 ranked rows"]
    R --> T["Outer WHERE rank <= 2<br/>3 rows"]
    T --> S["ORDER BY department, rank, employee<br/>final result"]
```

#### Step 1: Filter and aggregate paid orders

The `WHERE` in `paid_totals` selects orders 101, 103, 104, and 105. Order 102 is pending and is excluded. The half-open date interval includes all of 2024.

| employee_id | Matching orders | paid_amount |
|---:|---|---:|
| 2 | 101: 200 | 200 |
| 4 | 103: 300 | 300 |
| 5 | 104: 100, 105: 50 | 150 |

`GROUP BY` produces **one row per employee with paid orders**. Aggregating before joining prevents Eve's two order rows from multiplying her employee row later.

#### Step 2: Preserve departments and join totals

The first left join preserves all departments; Grace has no department and therefore does not match. The second left join supplies a paid total where present. Before grouping, the seven logical joined rows are:

| Department | Employee | `p.paid_amount` | After `COALESCE(..., 0)` |
|---|---|---:|---:|
| Engineering | Alice | NULL | 0 |
| Engineering | Bob | 200 | 200 |
| Engineering | Cara | NULL | 0 |
| Sales | Dan | 300 | 300 |
| Sales | Eve | 150 | 150 |
| HR | Frank | NULL | 0 |
| Support | NULL | NULL | 0 |

Support gets a null-extended row because it has no employee. `COALESCE` treats absence of paid orders as zero for this report; it does not change the stored data.

#### Step 3: Group and filter departments

| Department | Department paid total | `HAVING >= 200` |
|---|---:|---|
| Engineering | 200 | Keep |
| Sales | 450 | Keep |
| HR | 0 | Discard |
| Support | 0 | Discard |

`HAVING` applies to the **department aggregate**, not to individual employees. Notice that an employee with a paid total below 100 would still contribute to this department total: the individual threshold is applied later.

#### Step 4: Filter employees and calculate ranks

The inner joins retain employees in the two eligible departments who have a row in `paid_totals`. The `WHERE` then requires an individual total of at least 100. `DENSE_RANK` ranks those remaining rows separately within each department:

| Department | Employee | paid_amount | paid_rank |
|---|---|---:|---:|
| Engineering | Bob | 200 | 1 |
| Sales | Dan | 300 | 1 |
| Sales | Eve | 150 | 2 |

If another Sales employee had a total of 300, both would have rank 1 and Eve would still have rank 2. Because the rule is the top two **distinct totals**, more than two employees can appear for a department.

#### Step 5: Filter ranks and sort

The outer query can filter `paid_rank` because the window function has already been calculated in the CTE. All three sample rows pass. The final `ORDER BY` makes output deterministic:

| department_name | department_paid_amount | employee_name | paid_amount | paid_rank |
|---|---:|---|---:|---:|
| Engineering | 200 | Bob | 200 | 1 |
| Sales | 450 | Dan | 300 | 1 |
| Sales | 450 | Eve | 150 | 2 |

**What might happen physically?** PostgreSQL parses and plans the statement, estimates row counts using statistics, and selects operators. It might scan and aggregate orders, join with a hash or nested loop, then sort rows for the window calculation. A multiply referenced CTE may be materialized; planner decisions depend on PostgreSQL version, query, and data. The diagram is a logical explanation, not a measured plan.

To see the actual plan for your data, prepend `EXPLAIN (ANALYZE, BUFFERS)` to the complete `WITH ... SELECT` statement. Read the plan's child nodes before their parents, compare estimated and actual rows, and inspect loops, sorts, and buffer activity. `ANALYZE` executes the statement; use it carefully.

## 10. Intermediate: schema, constraints and data changes

**Question: Primary key vs unique constraint?** A primary key uniquely identifies each row and cannot contain nulls. A table has one primary key, which may be composite. A unique constraint enforces uniqueness on its columns; null treatment differs by database and options. A foreign key enforces that a non-null reference matches an allowed parent key; nullable foreign keys are permitted unless separately constrained.

**Question: What are `CHECK`, `NOT NULL`, and defaults?** `CHECK` enforces a predicate, `NOT NULL` rejects missing values, and `DEFAULT` supplies a value when a column is omitted or `DEFAULT` is specified. In PostgreSQL, a `CHECK` passes when its expression is true **or unknown**; combine it with `NOT NULL` if null is forbidden.

**Question: DDL, DML, and DCL?** DDL defines schema (`CREATE`, `ALTER`, `DROP`); DML reads or changes data (`SELECT`, `INSERT`, `UPDATE`, `DELETE`, depending on classification); DCL manages access (`GRANT`, `REVOKE`). Transaction control includes `BEGIN`, `COMMIT`, and `ROLLBACK`.

**Question: DELETE vs TRUNCATE vs DROP?** `DELETE` removes selected rows and can use `WHERE`; `TRUNCATE` removes all rows using different locking, trigger, identity, and foreign-key rules depending on the database; `DROP` removes the object itself. Do not assume any is universally non-transactional: PostgreSQL supports transactional rollback for these operations.

**Question: What is normalization?** 1NF uses atomic values and avoids repeating groups; 2NF removes partial dependencies on a composite candidate key; 3NF removes transitive dependencies of non-key attributes on a key. Normalization reduces update anomalies. Denormalization trades redundancy and write complexity for measured read or operational needs.

**Question: View vs materialized view?** A view stores a query definition; a materialized view stores results that must be refreshed, potentially becoming stale. Support, refresh behavior, indexing, and locking differ by engine.

**Question: Procedure vs function vs trigger?** Functions can often be used in expressions and return a value or relation; procedures are invoked as operations and may have different transaction-control rules. A trigger runs in response to configured events such as inserts or updates. Exact capabilities differ by engine. Triggers can enforce centralized behavior but can also obscure side effects and add write cost.

**Question: Temporary table vs CTE?** A temporary table is a database object with a defined lifetime, often usable across statements and potentially indexable; a CTE exists only within its statement. Temporary-table lifetime, visibility, and transaction behavior vary by engine. Choose based on reuse, execution plans, and operational needs, not a blanket performance rule.

## 11. Query optimization and execution plans

**Question: How do you optimize a slow query?**

1. Define correctness, expected row counts, latency target, workload, and representative parameters. Capture a baseline.
2. Inspect the actual plan and timings in a safe environment:

   ```sql
   EXPLAIN (ANALYZE, BUFFERS)
   SELECT employee_id, amount
   FROM orders
   WHERE employee_id = 5 AND ordered_on >= DATE '2024-02-01';
   ```

   `EXPLAIN ANALYZE` **executes** the statement, including writes and side effects; use care with production data. Look for large estimated-versus-actual row discrepancies, expensive scans, repeated loops, sorts or hash operations spilling to disk, and excessive buffer reads. A full scan is not automatically wrong.
3. Reduce unnecessary rows and columns; correct join cardinality; avoid repeated work where appropriate. Add or adjust indexes only for observed access patterns.
4. Keep statistics current (for example, PostgreSQL `ANALYZE`), check data skew and parameter sensitivity, then remeasure with realistic volumes and concurrency.
5. Verify identical results, edge cases, write overhead, storage, and other query plans before deployment; monitor and roll back if needed.

**Question: How does a B-tree index help?** The engine traverses an ordered tree to find qualifying keys, then may fetch table rows. It is useful for equality, ranges, and some ordered access; a sequential scan can still win when most rows match or the table is small.

```sql
CREATE INDEX orders_employee_date_idx ON orders (employee_id, ordered_on);
```

This is a candidate for equality on `employee_id` followed by a date range, and for some ordering by those columns. Leading-column order matters; a query on date alone may not benefit as much. PostgreSQL can sometimes use alternatives such as skip scans depending on version and costs. Indexes consume storage and increase write maintenance; do not create them without measuring.

**Question: What is a covering index?** An index containing the columns a query needs may enable an index-only scan. In PostgreSQL, `INCLUDE` can store non-key payload columns, but index-only scans still depend on visibility-map state. A covering index is not guaranteed to be selected.

**Question: What is a partial index?** It indexes only rows satisfying a predicate, such as paid orders:

```sql
CREATE INDEX orders_paid_employee_idx ON orders (employee_id)
WHERE status = 'paid';
```

This can be smaller than a full index, but PostgreSQL must be able to prove the query predicate implies the index predicate at planning time. Parameterized or differently expressed conditions may not qualify. A unique partial index can enforce uniqueness over a subset of rows.

**Question: Clustered vs nonclustered indexes?** In engines with a clustered index, the table's row storage is organized by that index's key, while nonclustered indexes are separate structures referencing rows. PostgreSQL's `CLUSTER` physically rearranges a table using an index at that time, but later writes do not maintain that ordering automatically. Terminology and storage details differ across engines.

**Question: What is a sargable predicate?** Informally, one that can be used effectively as an index search condition. For an indexed timestamp, prefer a half-open range over applying a function to every row:

```sql
-- For a timestamp column created_at:
-- WHERE created_at >= TIMESTAMP '2024-01-01'
--   AND created_at <  TIMESTAMP '2024-02-01'
```

Use the correct timestamp type and business time zone; a function-based expression index may be another option. Avoid assuming every function or every range will prevent or force an index.

**Question: Nested-loop, hash, and merge joins?** A nested loop probes one input for each row of the other, often good for small inputs or indexed lookups. A hash join builds a hash table on one input and probes it with the other, often useful for larger equality joins. A merge join walks suitably ordered inputs and can use existing order or require sorting. Actual cost depends on sizes, memory, skew, indexes, and estimates.

**Question: Why might an index not be used?** Low selectivity, a small table, stale statistics, incompatible predicates or types, ordering requirements, random I/O cost, or parameter-dependent plans can make a scan cheaper. Inspect the actual plan rather than forcing an index by habit.

**Question: How do you paginate reliably?** `LIMIT` with a large `OFFSET` may still scan or discard many rows and can shift under concurrent changes. Keyset pagination resumes after a unique, stable ordering key:

```sql
-- Next page after order_id 103; choose a different key if business order differs.
SELECT order_id, amount
FROM orders
WHERE order_id > 103
ORDER BY order_id
LIMIT 2;
```

For composite ordering, include every tie-breaker in the cursor. Stable ordering alone does not provide a consistent snapshot across separate transactions.

## 12. Advanced: transactions, concurrency and correctness

**Question: What is ACID?** Atomicity means a transaction commits all its changes or none; consistency means committed changes preserve declared invariants; isolation governs interactions between concurrent transactions; durability means committed changes survive failures subject to the database's durability configuration.

**Question: What are dirty reads, non-repeatable reads, and phantoms?** A dirty read observes uncommitted changes. A non-repeatable read sees a changed row on rereading. A phantom is a changed set of rows satisfying a predicate. Isolation-level names are standardized, but guarantees and implementations vary by engine.

In PostgreSQL, `READ COMMITTED` uses a new snapshot per statement; `REPEATABLE READ` uses a transaction snapshot and can still admit serialization anomalies; `SERIALIZABLE` detects dangerous patterns and may abort a transaction. Applications must retry the **entire transaction** after serialization failures. PostgreSQL does not permit dirty reads even at its `READ UNCOMMITTED` setting.

**Question: What is MVCC?** Multi-version concurrency control maintains row versions so readers can see an appropriate snapshot while writes proceed. In PostgreSQL, vacuum reclaims obsolete versions when safe; long-running transactions can delay cleanup. MVCC does not eliminate all locks or write conflicts.

**Question: How do you prevent a lost update?** Use an atomic update, explicit row locking, or optimistic version checking according to the invariant. For example, a conditional atomic debit can avoid a read-then-write race:

```sql
-- Given accounts(account_id, balance), and a positive :amount parameter:
UPDATE accounts
SET balance = balance - :amount
WHERE account_id = :account_id AND balance >= :amount
RETURNING balance;
```

The application must verify exactly one row was returned; zero can mean a missing account or insufficient balance. `:amount` and `:account_id` are illustrative bind placeholders; PostgreSQL drivers may use `$1`, `$2`, etc. A transfer also needs an atomic credit, transaction boundaries, consistent lock ordering, and appropriate error handling.

**Question: What is a deadlock?** Transactions can each hold a lock the other needs. The database detects or times out the cycle and aborts a participant. Reduce risk with consistent lock ordering and short transactions; handle rollback and safe retries.

**Question: What is an upsert?** An insert that handles a uniqueness conflict. In PostgreSQL:

```sql
-- Given settings(setting_key PRIMARY KEY, setting_value):
INSERT INTO settings (setting_key, setting_value)
VALUES ('theme', 'dark')
ON CONFLICT (setting_key)
DO UPDATE SET setting_value = EXCLUDED.setting_value;
```

The unique key defines the conflict. Specify the desired update semantics and concurrency behavior; upsert syntax differs by database.

## 13. Lead-level design and operational questions

**Question: How do you enforce invariants under concurrent writes?** Prefer database constraints for enforceable rules, such as unique and foreign keys. For multi-row or cross-table invariants, select an appropriate combination of transaction isolation, locking, schema design, and retries. Validate with concurrent tests; application-side checks alone can race.

**Question: How do you diagnose a query that is fast locally but slow in production?** Compare actual plans, data volume and distribution, statistics, indexes, parameter values, cache state, memory, I/O, locks, concurrency, and database versions. Capture evidence and reproduce safely with representative data. Avoid copying sensitive production data to an unapproved environment.

**Question: How do partitioning and sharding differ?** Partitioning divides a logical table into smaller pieces within a database; pruning can skip partitions when predicates constrain the partition key. Sharding distributes data across independent databases or nodes, adding routing, cross-shard query, rebalancing, and transaction complexity. Neither replaces good indexing or fixes every slow query.

**Question: OLTP vs OLAP?** OLTP workloads typically have many short, concurrent transactions and frequent writes; OLAP workloads tend toward large scans and aggregations for analysis. Row-oriented transactional schemas and column-oriented analytical systems have different strengths. A star schema organizes facts around dimensions, but its grain and handling of changing dimensions must be explicitly defined.

**Question: When would you denormalize or cache?** After measuring a bottleneck and defining acceptable freshness, consistency, invalidation, recovery, and write-amplification costs. Protect correctness with a clear source of truth and monitor drift.

**Question: How should a large schema change be deployed?** Use an expand–migrate–contract approach: add backward-compatible schema, deploy compatible readers and writers, backfill in bounded batches, verify data and constraints, switch reads, then remove old structures after all consumers migrate. Consider locks, replication lag, rollback, and online-index capabilities specific to the database.

**Question: How do you secure SQL access?** Use parameterized queries for values, allowlist dynamic identifiers and sort directions, grant least privilege, protect credentials, and audit sensitive access. Bind parameters do not substitute for identifiers. Treat user input as data rather than concatenating it into SQL.

**Question: What should production database monitoring cover?** Latency percentiles, throughput, errors, slow-query plans, connection saturation, locks and deadlocks, CPU, I/O, storage, replication lag, backup success, and restore tests. Define service objectives and alert on user impact as well as resource symptoms.

## 14. Quick reference

| Need | Common tool | Important caveat |
|---|---|---|
| Match related rows | `INNER JOIN` | One-to-many matches multiply rows |
| Keep unmatched left rows | `LEFT JOIN` | Right-side `WHERE` filters may remove them |
| Keep unmatched rows from both sides | `FULL OUTER JOIN` | Not supported directly by every engine |
| Test presence or absence | `EXISTS` / `NOT EXISTS` | `NOT IN` behaves differently with nulls |
| Aggregate then filter | `GROUP BY` / `HAVING` | `COUNT(*)` includes null-extended rows |
| Combine results | `UNION ALL` / `UNION` | `UNION` removes duplicate tuples |
| Rank distinct values | `DENSE_RANK()` | Filter the rank in an outer query |
| Reuse a query in one statement | CTE | Not inherently materialized or faster |
| Inspect performance | `EXPLAIN (ANALYZE, BUFFERS)` | Executes the query; plans are data-dependent |
| Make ordered results reproducible | `ORDER BY` with a unique tie-breaker | Window order and final output order are separate |
