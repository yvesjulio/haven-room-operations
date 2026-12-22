# Haven — Accommodation Room Operations

**Academic context:** Java programming and Software Modeling & Design coursework. A student prototype that connects a Java 17 HTTP backend, Oracle through JDBC, and HTML/CSS/JavaScript. The database is the source of truth. It is not a production hotel platform.

## Assignment requirements (paraphrased)
The software modeling assignment asks for structural and behavioral UML models for accommodation operations: maintain rooms, reservations and room availability; handle check-in/check-out, housekeeping, maintenance and inspection. Relate system actors and workflows through use-case, sequence and other UML models. This implementation demonstrates a subset of those requirements with staff roles and database-backed workflows.

## What the code demonstrates
- SQL schema, constraints, PL/SQL procedure and trigger, role-based access and JDBC transactions.
- Reservation overlap checking and room lifecycle: Available → Reserved → Occupied → Cleaning → Inspection → Available.
- Java collections: HashMap indexing and a FIFO ArrayDeque.
- Salted password hashing with PBKDF2 and prepared statements.

## Run locally
1. Install Java 17+, Maven and Oracle XE/Free with a running PDB.
2. As a PDB administrator, review `database/00_create_user_as_system.sql` and replace the placeholder with a new local password. Run it once to create a dedicated development schema.
3. Connect as the new schema user and run `01_schema_and_data.sql`, `02_procedures_and_triggers.sql`, and `03_staff_messages.sql` in order.
4. Set environment variables and run:

```bash
export DB_URL='jdbc:oracle:thin:@localhost:1521/XEPDB1'
export DB_USER='room_app'
export DB_PASSWORD='YOUR_LOCAL_PASSWORD'
export ADMIN_PASSWORD='YOUR_UNIQUE_FIRST_RUN_PASSWORD'
mvn clean compile exec:java
```

Open http://localhost:8080 and sign in with the initial admin account and password you supplied on first startup. Use only test data.

## Limitations
The room status model is simplified and is not a full future-reservation scheduler. Local demo only; no production HTTPS, rate limiting, payment processing or multi-property tenancy. The public copy excludes local credentials, generated build output and backups. UML assignment source requirements were summarized rather than reproducing the original exam/assignment sheet.
