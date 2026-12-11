# Base Reuse & Project Cloning Guide

This backend was built as a **Reusable Enterprise Spring Boot Starter**. Follow the steps below whenever starting a new project (e.g., Sales Management, School Management, HRM, Booking, E-Commerce).

---

## Step 1: Copy / Clone the Repository

```powershell
git clone <your-base-repo-url> my-new-project
cd my-new-project
Remove-Item -Recurse -Force .git
git init
```

---

## Step 2: Rename Maven Coordinates & Package Name

1. **Update `backend/pom.xml`:**
   - `<groupId>com.yourcompany</groupId>`
   - `<artifactId>sales-management</artifactId>`
   - `<name>sales-management</name>`

2. **Rename Base Java Package:**
   - Move `backend/src/main/java/com/example/hotelmanagement` -> `backend/src/main/java/com/yourcompany/salesmanagement`
   - Move `backend/src/test/java/com/example/hotelmanagement` -> `backend/src/test/java/com/yourcompany/salesmanagement`
   - Rename `HotelmanagementApplication.java` -> `SalesManagementApplication.java` (and `HotelmanagementApplicationTests.java`).
   - Run global search-and-replace across `backend/src` and `application-dev.yml` / `application-test.yml` / `application-prod.yml`:
     - Replace `com.example.hotelmanagement` -> `com.yourcompany.salesmanagement`

---

## Step 3: Update Environment & Database Configuration

1. Create a fresh MySQL 8 database for the new project:
   ```sql
   CREATE DATABASE sales_management CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
   ```
2. Copy `backend/.env.example` to `backend/.env` and update:
   - `APP_NAME=Sales Management System` (automatically updates Admin UI header, sidebar, page titles, and Swagger OpenAPI title!)
   - `DB_NAME=sales_management`
   - `JWT_SIGNING_KEY=<generate-new-random-32+-char-key>`
   - `CORS_ALLOWED_ORIGINS=http://localhost:5173`
3. Also update the default fallback `DB_NAME` in `backend/src/main/resources/application-dev.yml` if desired.

---

## Step 4: Handling Domain Migrations

- **Keep `V1__init_base_schema.sql` intact** — every project needs `roles`, `users`, `user_roles`, and `refresh_tokens`.
- If you need custom roles for the new domain (e.g., `CASHIER`, `TEACHER`, `HR_MANAGER`), add `V2__seed_domain_roles.sql`:
  ```sql
  INSERT INTO roles (code, name, description, created_at, updated_at)
  VALUES ('MANAGER', 'Branch Manager', 'Branch operations management', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6));
  ```
- Add your domain tables starting from `V3__create_<domain>_tables.sql`.
- **Important if connecting to an existing pre-populated database:** Inspect existing tables first before enabling Flyway; only configure `spring.flyway.baseline-on-migrate=true` with an explicit `baseline-version` after verifying no table name collisions exist.

---

## Step 5: Verify & Start Building Domain Modules

Run the test suite to verify the renamed package compiles and passes all security & API checks:

```powershell
cd backend
.\mvnw.cmd clean test
.\mvnw.cmd spring-boot:run
```

Then add your new business modules under `modules/<domain-module>/` (e.g., `modules/product/`, `modules/order/`) without touching `common/`, `security/`, or `modules/auth/`.
